package dev.shreyansh.goldenrecord.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import java.util.TreeSet;

/** One member row as a source exported it. eventDate is the snapshot date of its file. */
public record SourceMember(String memberKey, LocalDate eventDate, String firstName, String lastName, String sex,
		Integer birthYear, String preferredLanguage, String phone, String careManager, Integer riskTier,
		List<String> openGaps, Instant lastContactAt, String lastContactOutcome, String optOutRaw,
		String enrollmentStatus) {

	public String matchKey() {
		return Normalizer.matchKey(this.memberKey, this.lastName, this.birthYear, this.phone);
	}

	/** True when this row alone would allow a call: the member is active and has not opted out. */
	public boolean allowsContact() {
		return allowsContact(this.optOutRaw, this.enrollmentStatus);
	}

	public static boolean allowsContact(String optOutRaw, String enrollmentStatus) {
		return "active".equals(Normalizer.status(enrollmentStatus)) && !Normalizer.optOut(optOutRaw).optedOut();
	}

	/** A hash of the row's content without its event date. Equal rows have equal hashes. */
	public String rowHash() {
		return Hashes.sha256(String.join("\u001f", this.memberKey, text(this.firstName), text(this.lastName),
				text(this.sex), text(this.birthYear), text(this.preferredLanguage), text(this.phone),
				text(this.careManager), text(this.riskTier), String.join(",", new TreeSet<>(this.openGaps)),
				text(this.lastContactAt), text(this.lastContactOutcome), text(this.optOutRaw),
				text(this.enrollmentStatus)));
	}

	private static String text(Object value) {
		return (value == null) ? "\u0000" : value.toString();
	}

	/** SHA-256 as lower-case hex. */
	public static final class Hashes {

		private Hashes() {
		}

		public static String sha256(String text) {
			try {
				return HexFormat.of()
					.formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
			}
			catch (NoSuchAlgorithmException ex) {
				throw new IllegalStateException(ex);
			}
		}

	}

}
