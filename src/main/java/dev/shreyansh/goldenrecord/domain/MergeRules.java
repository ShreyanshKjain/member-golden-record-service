package dev.shreyansh.goldenrecord.domain;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/** Turns source rows and claims into golden records. Pure code: the same input always gives the same output. */
public final class MergeRules {

	private MergeRules() {
	}

	public static List<GoldenMember> merge(Collection<SourceMember> rows, Collection<Claim> claims) {
		Map<String, List<SourceMember>> groups = new TreeMap<>();
		for (SourceMember row : rows) {
			groups.computeIfAbsent(row.matchKey(), key -> new ArrayList<>()).add(row);
		}
		Map<String, List<Claim>> claimsByKey = new HashMap<>();
		for (Claim claim : claims) {
			claimsByKey.computeIfAbsent(claim.memberKey(), key -> new ArrayList<>()).add(claim);
		}
		List<GoldenMember> golden = new ArrayList<>();
		for (Map.Entry<String, List<SourceMember>> group : groups.entrySet()) {
			golden.add(mergeGroup(group.getKey(), group.getValue(), claimsByKey));
		}
		golden.sort(Comparator.comparing(GoldenMember::goldenId));
		return golden;
	}

	static GoldenMember mergeGroup(String matchKey, List<SourceMember> group, Map<String, List<Claim>> claimsByKey) {
		List<SourceMember> rows = new ArrayList<>(group);
		rows.sort(Comparator.comparing(SourceMember::memberKey));
		// The lowest member_key is the golden id, and its row gives the plain fields.
		SourceMember base = rows.get(0);
		List<String> sourceKeys = rows.stream().map(SourceMember::memberKey).toList();

		// Open gaps: the gaps of every row, each with the date of the newest export that lists it.
		// A closing claim removes a gap when its service date is on or after that date.
		TreeMap<String, LocalDate> gaps = new TreeMap<>();
		for (SourceMember row : rows) {
			for (String gap : row.openGaps()) {
				gaps.merge(gap, row.eventDate(), (listed, other) -> other.isAfter(listed) ? other : listed);
			}
		}
		for (String key : sourceKeys) {
			for (Claim claim : claimsByKey.getOrDefault(key, List.of())) {
				LocalDate listedOn = gaps.get(claim.code());
				if (claim.closesGap() && listedOn != null && !claim.serviceDate().isBefore(listedOn)) {
					gaps.remove(claim.code());
				}
			}
		}

		// Consent: an opt-out in any row wins.
		Normalizer.OptOut optOut = Normalizer.OptOut.NOT_OPTED_OUT;
		for (SourceMember row : rows) {
			Normalizer.OptOut value = Normalizer.optOut(row.optOutRaw());
			if (value.ordinal() > optOut.ordinal()) {
				optOut = value;
			}
		}

		// Status: deceased wins, then any other status that is not active.
		String status = "active";
		for (SourceMember row : rows) {
			String value = Normalizer.status(row.enrollmentStatus());
			if (statusRank(value) > statusRank(status)) {
				status = value;
			}
		}

		// Care manager: two different names are a conflict, and then the member has none until someone decides.
		TreeSet<String> managers = new TreeSet<>();
		for (SourceMember row : rows) {
			if (row.careManager() != null && !row.careManager().isBlank()) {
				managers.add(row.careManager().trim());
			}
		}
		boolean conflict = managers.size() > 1;
		String careManager = (managers.size() == 1) ? managers.first() : null;

		SourceMember latest = base;
		for (SourceMember row : rows) {
			if (row.lastContactAt() != null
					&& (latest.lastContactAt() == null || row.lastContactAt().isAfter(latest.lastContactAt()))) {
				latest = row;
			}
		}
		boolean needsPhoneUpdate = "wrong_number".equals(latest.lastContactOutcome());

		// The checks run in this order, so a deceased or opted-out member can never reach a list.
		String offListReason = null;
		if (!"active".equals(status)) {
			offListReason = "not_active";
		}
		else if (optOut.optedOut()) {
			offListReason = "opted_out";
		}
		else if (conflict) {
			offListReason = "care_manager_conflict";
		}
		else if (careManager == null) {
			offListReason = "no_care_manager";
		}

		return new GoldenMember(base.memberKey(), matchKey, sourceKeys, base.firstName(), base.lastName(), base.sex(),
				base.birthYear(), base.preferredLanguage(), base.phone(), careManager, conflict,
				List.copyOf(managers), base.riskTier(), List.copyOf(gaps.keySet()), latest.lastContactAt(),
				latest.lastContactOutcome(), needsPhoneUpdate, optOut.optedOut(), optOut.reason(), status,
				offListReason == null, offListReason);
	}

	private static int statusRank(String status) {
		if ("active".equals(status)) {
			return 0;
		}
		return "deceased".equals(status) ? 2 : 1;
	}

}
