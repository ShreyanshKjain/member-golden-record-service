package dev.shreyansh.goldenrecord.ingest;

import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import org.springframework.boot.json.JsonParserFactory;

import dev.shreyansh.goldenrecord.domain.Claim;
import dev.shreyansh.goldenrecord.domain.SourceMember;

/** Reads an export file. A row that fails validation is rejected with a reason, and the rest of the file still loads. */
public final class ExportParser {

	/** A rejected row. It keeps the reason and the member_key, never the row's values. */
	public record Rejected(int rowNumber, String memberKey, String reason) {
	}

	public record MemberPage(LocalDate snapshotDate, List<SourceMember> rows, List<Rejected> rejected, int rowsRead) {
	}

	public record ClaimFeed(List<Claim> rows, List<Rejected> rejected, int rowsRead) {
	}

	private static final String KEY_PATTERN = "[A-Za-z0-9._-]{1,64}";

	private ExportParser() {
	}

	public static Map<String, Object> root(String json) {
		return JsonParserFactory.getJsonParser().parseMap(json);
	}

	/** A member page has a snapshot_date. The claims feed has none. */
	public static boolean isMemberPage(Map<String, Object> root) {
		return root.containsKey("snapshot_date");
	}

	public static MemberPage parseMembers(Map<String, Object> root) {
		LocalDate snapshot = date(root.get("snapshot_date"));
		if (snapshot == null) {
			throw new IllegalArgumentException("snapshot_date is missing or is not a date");
		}
		List<SourceMember> rows = new ArrayList<>();
		List<Rejected> rejected = new ArrayList<>();
		int number = 0;
		for (Object item : data(root)) {
			number++;
			if (!(item instanceof Map<?, ?> row)) {
				rejected.add(new Rejected(number, null, "the row is not an object"));
				continue;
			}
			String key = text(row.get("member_key"));
			if (key == null || !key.matches(KEY_PATTERN)) {
				rejected.add(new Rejected(number, null, "member_key is missing or malformed"));
				continue;
			}
			try {
				rows.add(new SourceMember(key, snapshot, text(row.get("first_name")), text(row.get("last_name")),
						text(row.get("sex")), integer(row.get("birth_year"), "birth_year"),
						text(row.get("preferred_language")), text(row.get("phone")), text(row.get("care_manager")),
						integer(row.get("risk_tier"), "risk_tier"), gaps(row.get("open_gaps")),
						instant(row.get("last_contact_at")), text(row.get("last_contact_outcome")),
						text(row.get("outreach_opt_out")), text(row.get("enrollment_status"))));
			}
			catch (IllegalArgumentException ex) {
				rejected.add(new Rejected(number, key, ex.getMessage()));
			}
		}
		return new MemberPage(snapshot, rows, rejected, number);
	}

	public static ClaimFeed parseClaims(Map<String, Object> root) {
		List<Claim> rows = new ArrayList<>();
		List<Rejected> rejected = new ArrayList<>();
		int number = 0;
		for (Object item : data(root)) {
			number++;
			if (!(item instanceof Map<?, ?> row)) {
				rejected.add(new Rejected(number, null, "the row is not an object"));
				continue;
			}
			String key = text(row.get("member_key"));
			if (key == null || !key.matches(KEY_PATTERN)) {
				rejected.add(new Rejected(number, null, "member_key is missing or malformed"));
				continue;
			}
			String code = text(row.get("code"));
			LocalDate serviceDate = date(row.get("service_date"));
			if (code == null || code.isBlank()) {
				rejected.add(new Rejected(number, key, "code is missing"));
			}
			else if (serviceDate == null) {
				rejected.add(new Rejected(number, key, "service_date is missing or is not a date"));
			}
			else {
				rows.add(new Claim(key, code.trim(), serviceDate, date(row.get("received_date")), text(row.get("note"))));
			}
		}
		return new ClaimFeed(rows, rejected, number);
	}

	private static List<?> data(Map<String, Object> root) {
		if (root.get("data") instanceof List<?> list) {
			return list;
		}
		throw new IllegalArgumentException("data is missing or is not a list");
	}

	private static String text(Object value) {
		return (value == null) ? null : value.toString();
	}

	private static Integer integer(Object value, String field) {
		if (value == null) {
			return null;
		}
		if (value instanceof Number number && number.doubleValue() == Math.rint(number.doubleValue())
				&& Math.abs(number.doubleValue()) <= Integer.MAX_VALUE) {
			return number.intValue();
		}
		throw new IllegalArgumentException(field + " is not a whole number");
	}

	private static List<String> gaps(Object value) {
		if (value == null) {
			return List.of();
		}
		if (!(value instanceof List<?> list)) {
			throw new IllegalArgumentException("open_gaps is not a list");
		}
		TreeSet<String> gaps = new TreeSet<>();
		for (Object item : list) {
			if (item == null || item.toString().isBlank() || item.toString().contains(",")) {
				throw new IllegalArgumentException("open_gaps holds a value that is not a measure code");
			}
			gaps.add(item.toString().trim());
		}
		return List.copyOf(gaps);
	}

	private static Instant instant(Object value) {
		if (value == null || value.toString().isBlank()) {
			return null;
		}
		try {
			return Instant.parse(value.toString());
		}
		catch (DateTimeParseException ex) {
			throw new IllegalArgumentException("last_contact_at is not a time");
		}
	}

	private static LocalDate date(Object value) {
		if (value == null) {
			return null;
		}
		try {
			return LocalDate.parse(value.toString());
		}
		catch (DateTimeParseException ex) {
			return null;
		}
	}

}
