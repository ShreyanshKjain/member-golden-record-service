package dev.shreyansh.goldenrecord.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.Test;

class MergeRulesTest {

	private static final LocalDate EXPORT_DATE = LocalDate.parse("2026-12-14");

	private static SourceMember row(String key, String first, String last, int year, String phone, String manager,
			List<String> gaps, String optOut, String status) {
		return new SourceMember(key, EXPORT_DATE, first, last, "F", year, "en", phone, manager, 2, gaps,
				Instant.parse("2026-11-01T10:00:00Z"), "voicemail", optOut, status);
	}

	private static GoldenMember only(List<GoldenMember> golden) {
		assertThat(golden).hasSize(1);
		return golden.get(0);
	}

	@Test
	void twoKeysForOnePersonBecomeOneGoldenRecord() {
		GoldenMember golden = only(MergeRules.merge(List.of(
				row("T-200", "Patricia", "Stone", 1967, "(816) 555-0199", "Chandra P.", List.of("CBP"), "N", "active"),
				row("T-100", "Pat", "Stone", 1967, "816.555.0199", "Chandra P.", List.of("CBP"), "0", "active")),
				List.of()));
		assertThat(golden.goldenId()).isEqualTo("T-100");
		assertThat(golden.sourceKeys()).containsExactly("T-100", "T-200");
		assertThat(golden.firstName()).isEqualTo("Pat");
		assertThat(golden.careManager()).isEqualTo("Chandra P.");
		assertThat(golden.onOutreachList()).isTrue();
	}

	@Test
	void unlikeFirstNamesStillMergeWhenTheThreeFieldsMatch() {
		// The known risk of this rule: twins on one phone become one record.
		assertThat(MergeRules.merge(List.of(
				row("T-1", "Ann", "Stone", 1990, "(816) 555-0101", "Gomez L.", List.of("GSD"), "N", "active"),
				row("T-2", "Beth", "Stone", 1990, "(816) 555-0101", "Gomez L.", List.of("GSD"), "N", "active")),
				List.of()))
			.hasSize(1);
	}

	@Test
	void sharedPhoneAloneDoesNotMerge() {
		assertThat(MergeRules.merge(List.of(
				row("T-1", "Ann", "Stone", 1990, "(816) 555-0101", "Gomez L.", List.of("GSD"), "N", "active"),
				row("T-2", "Raj", "Mehta", 1985, "(816) 555-0101", "Gomez L.", List.of("GSD"), "N", "active")),
				List.of()))
			.hasSize(2);
	}

	@Test
	void theGapsOfBothRowsAreKept() {
		GoldenMember golden = only(MergeRules.merge(List.of(
				row("T-1", "Liz", "Kent", 1963, "(816) 555-0152", "Alvarez R.", List.of("BCS-E"), "N", "active"),
				row("T-2", "Elizabeth", "Kent", 1963, "(816) 555-0152", "Alvarez R.", List.of("BCS-E", "GSD"), "N",
						"active")),
				List.of()));
		assertThat(golden.openGaps()).containsExactly("BCS-E", "GSD");
	}

	@Test
	void anOptOutInAnyRowWins() {
		GoldenMember golden = only(MergeRules.merge(List.of(
				row("T-1", "Liz", "Kent", 1963, "(816) 555-0152", "Alvarez R.", List.of("GSD"), "N", "active"),
				row("T-2", "Elizabeth", "Kent", 1963, "(816) 555-0152", "Alvarez R.", List.of("GSD"), "yes", "active")),
				List.of()));
		assertThat(golden.optedOut()).isTrue();
		assertThat(golden.optOutReason()).isEqualTo("said_so");
		assertThat(golden.onOutreachList()).isFalse();
		assertThat(golden.offListReason()).isEqualTo("opted_out");
	}

	@Test
	void aBlankOptOutKeepsTheMemberOffTheLists() {
		GoldenMember golden = only(MergeRules.merge(
				List.of(row("T-1", "Ann", "Stone", 1990, "(816) 555-0101", "Gomez L.", List.of("GSD"), "", "active")),
				List.of()));
		assertThat(golden.optedOut()).isTrue();
		assertThat(golden.optOutReason()).isEqualTo("blank");
		assertThat(golden.onOutreachList()).isFalse();
	}

	@Test
	void twoCareManagersHoldTheMemberOffAllLists() {
		GoldenMember golden = only(MergeRules.merge(List.of(
				row("T-1", "Liz", "Kent", 1963, "(816) 555-0152", "Alvarez R.", List.of("GSD"), "N", "active"),
				row("T-2", "Elizabeth", "Kent", 1963, "(816) 555-0152", "Jackson D.", List.of("GSD"), "N", "active")),
				List.of()));
		assertThat(golden.careManagerConflict()).isTrue();
		assertThat(golden.careManager()).isNull();
		assertThat(golden.careManagerCandidates()).containsExactly("Alvarez R.", "Jackson D.");
		assertThat(golden.onOutreachList()).isFalse();
		assertThat(golden.offListReason()).isEqualTo("care_manager_conflict");
	}

	@Test
	void aDeceasedMemberIsNeverListed() {
		GoldenMember golden = only(MergeRules.merge(List.of(row("T-1", "Ann", "Stone", 1950, "(816) 555-0101",
				"Gomez L.", List.of("CBP", "GSD", "BCS-E"), "no", "deceased")), List.of()));
		assertThat(golden.onOutreachList()).isFalse();
		assertThat(golden.offListReason()).isEqualTo("not_active");
	}

	@Test
	void onlyActiveMembersAreListed() {
		for (String status : new String[] { "pending", "disenrolled", "", "something_new" }) {
			GoldenMember golden = only(MergeRules.merge(List
				.of(row("T-1", "Ann", "Stone", 1950, "(816) 555-0101", "Gomez L.", List.of("CBP"), "N", status)),
					List.of()));
			assertThat(golden.onOutreachList()).as(status).isFalse();
			assertThat(golden.offListReason()).as(status).isEqualTo("not_active");
		}
	}

	@Test
	void aClosingClaimOnOrAfterTheExportDateClosesTheGap() {
		SourceMember member = row("T-1", "Ann", "Stone", 1950, "(816) 555-0101", "Gomez L.", List.of("CBP", "GSD"),
				"N", "active");
		Claim closing = new Claim("T-1", "CBP", LocalDate.parse("2026-12-15"), LocalDate.parse("2026-12-17"),
				"closes_gap");
		assertThat(only(MergeRules.merge(List.of(member), List.of(closing))).openGaps()).containsExactly("GSD");
	}

	@Test
	void anInformationalOrOlderClaimClosesNothing() {
		SourceMember member = row("T-1", "Ann", "Stone", 1950, "(816) 555-0101", "Gomez L.", List.of("CBP", "GSD"),
				"N", "active");
		Claim informational = new Claim("T-1", "CBP", LocalDate.parse("2026-12-15"), null, "informational");
		Claim older = new Claim("T-1", "GSD", LocalDate.parse("2026-12-01"), null, "closes_gap");
		assertThat(only(MergeRules.merge(List.of(member), List.of(informational, older))).openGaps())
			.containsExactly("CBP", "GSD");
	}

	@Test
	void aClaimIsComparedWithTheNewestExportThatListsItsGap() {
		SourceMember older = new SourceMember("T-1", LocalDate.parse("2026-12-01"), "Liz", "Kent", "F", 1963, "en",
				"(816) 555-0152", "Alvarez R.", 2, List.of("BCS-E", "GSD"), null, null, "N", "active");
		SourceMember newer = new SourceMember("T-2", EXPORT_DATE, "Elizabeth", "Kent", "F", 1963, "en",
				"(816) 555-0152", "Alvarez R.", 2, List.of("GSD"), null, null, "N", "active");
		List<Claim> claims = List.of(new Claim("T-1", "BCS-E", LocalDate.parse("2026-12-01"), null, "closes_gap"),
				new Claim("T-1", "GSD", LocalDate.parse("2026-12-05"), null, "closes_gap"));
		// BCS-E was last listed on 1 December, so a claim dated that same day closes it.
		// GSD is still listed on 14 December, so a claim of 5 December does not close it.
		assertThat(only(MergeRules.merge(List.of(older, newer), claims)).openGaps()).containsExactly("GSD");
	}

	@Test
	void aClaimOnTheSecondKeyReachesTheGoldenRecord() {
		GoldenMember golden = only(MergeRules.merge(List.of(
				row("T-100", "Pat", "Stone", 1967, "(816) 555-0199", "Chandra P.", List.of("CBP", "GSD"), "N",
						"active"),
				row("T-200", "Patricia", "Stone", 1967, "(816) 555-0199", "Chandra P.", List.of("CBP", "GSD"), "N",
						"active")),
				List.of(new Claim("T-200", "CBP", LocalDate.parse("2026-12-16"), null, "closes_gap"))));
		assertThat(golden.goldenId()).isEqualTo("T-100");
		assertThat(golden.openGaps()).containsExactly("GSD");
	}

	@Test
	void aWrongNumberKeepsTheMemberOnTheListWithAFlag() {
		SourceMember member = new SourceMember("T-1", EXPORT_DATE, "Ann", "Stone", "F", 1950, "en", "(816) 555-0101",
				"Gomez L.", 2, List.of("CBP"), Instant.parse("2026-11-01T10:00:00Z"), "wrong_number", "N", "active");
		GoldenMember golden = only(MergeRules.merge(List.of(member), List.of()));
		assertThat(golden.needsPhoneUpdate()).isTrue();
		assertThat(golden.onOutreachList()).isTrue();
	}

	@Test
	void twoOfTheThreeFieldsAreNotEnoughToMerge() {
		SourceMember ann = row("T-1", "Ann", "Stone", 1990, "(816) 555-0101", "Gomez L.", List.of("GSD"), "N",
				"active");
		SourceMember otherYear = row("T-2", "Ann", "Stone", 1991, "(816) 555-0101", "Gomez L.", List.of("GSD"), "N",
				"active");
		SourceMember otherPhone = row("T-2", "Ann", "Stone", 1990, "(816) 555-0102", "Gomez L.", List.of("GSD"), "N",
				"active");
		SourceMember otherName = row("T-2", "Ann", "Stowe", 1990, "(816) 555-0101", "Gomez L.", List.of("GSD"), "N",
				"active");
		for (SourceMember other : List.of(otherYear, otherPhone, otherName)) {
			assertThat(MergeRules.merge(List.of(ann, other), List.of())).hasSize(2);
		}
	}

	@Test
	void aDeceasedRowOnEitherKeyKeepsTheMergedMemberOffTheLists() {
		GoldenMember golden = only(MergeRules.merge(List.of(
				row("T-1", "Liz", "Kent", 1963, "(816) 555-0152", "Alvarez R.", List.of("GSD"), "N", "active"),
				row("T-2", "Elizabeth", "Kent", 1963, "(816) 555-0152", "Alvarez R.", List.of("GSD"), "N", "deceased")),
				List.of()));
		assertThat(golden.goldenId()).isEqualTo("T-1");
		assertThat(golden.enrollmentStatus()).isEqualTo("deceased");
		assertThat(golden.onOutreachList()).isFalse();
		assertThat(golden.offListReason()).isEqualTo("not_active");
	}

	@Test
	void theLatestContactOfTheMergedRowsSetsTheWrongNumberFlag() {
		SourceMember earlier = new SourceMember("T-1", EXPORT_DATE, "Liz", "Kent", "F", 1963, "en", "(816) 555-0152",
				"Alvarez R.", 2, List.of("GSD"), Instant.parse("2026-10-01T10:00:00Z"), "voicemail", "N", "active");
		SourceMember later = new SourceMember("T-2", EXPORT_DATE, "Elizabeth", "Kent", "F", 1963, "en",
				"(816) 555-0152", "Alvarez R.", 2, List.of("GSD"), Instant.parse("2026-11-20T10:00:00Z"),
				"wrong_number", "N", "active");
		GoldenMember golden = only(MergeRules.merge(List.of(earlier, later), List.of()));
		assertThat(golden.lastContactOutcome()).isEqualTo("wrong_number");
		assertThat(golden.needsPhoneUpdate()).isTrue();
		assertThat(golden.onOutreachList()).isTrue();
	}

	@Test
	void theResultDoesNotDependOnTheOrderOfTheRows() {
		List<SourceMember> rows = new ArrayList<>(List.of(
				row("T-3", "Liz", "Kent", 1963, "(816) 555-0152", "Alvarez R.", List.of("BCS-E"), "N", "active"),
				row("T-1", "Elizabeth", "Kent", 1963, "(816) 555-0152", "Jackson D.", List.of("GSD"), "", "active"),
				row("T-2", "Raj", "Mehta", 1985, "(816) 555-0101", "Gomez L.", List.of("CBP"), "N", "active")));
		List<GoldenMember> first = MergeRules.merge(rows, List.of());
		Collections.reverse(rows);
		assertThat(MergeRules.merge(rows, List.of())).isEqualTo(first);
	}

}
