package dev.shreyansh.goldenrecord.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

class TodaysTwentyTest {

	private static final LocalDate YEAR_END = LocalDate.parse("2026-12-31");

	private static final TodaysTwenty.Boost BOOST = new TodaysTwenty.Boost(true, 6, YEAR_END);

	/** A day with no boost: 60 days before the cutoff. */
	private static final LocalDate QUIET_DAY = YEAR_END.minusDays(60);

	private static GoldenMember member(String key, Integer riskTier, List<String> gaps, Instant lastContactAt,
			boolean onList) {
		return new GoldenMember(key, "k|" + key, List.of(key), "First", "Last", "F", 1970, "en", "(816) 555-0100",
				"Gomez L.", false, List.of("Gomez L."), riskTier, gaps, lastContactAt, null, false, !onList,
				onList ? null : "said_so", "active", onList, onList ? null : "opted_out");
	}

	private static Instant daysBefore(LocalDate day, int days) {
		return Instant.parse(day.minusDays(days) + "T15:00:00Z");
	}

	@Test
	void theBoostAppliesAt29DaysAndNotAt30Or31() {
		assertThat(BOOST.daysLeft(YEAR_END.minusDays(29))).isEqualTo(29);
		assertThat(BOOST.appliesOn(YEAR_END.minusDays(31))).isFalse();
		assertThat(BOOST.appliesOn(YEAR_END.minusDays(30))).isFalse();
		assertThat(BOOST.appliesOn(YEAR_END.minusDays(29))).isTrue();
		assertThat(BOOST.appliesOn(YEAR_END)).isTrue();
		assertThat(BOOST.appliesOn(YEAR_END.plusDays(1))).isFalse();
	}

	@Test
	void theBaseScoreIsRiskTierTimesOpenGapsPlusWeeksSinceTheLastContact() {
		GoldenMember member = member("M-1", 3, List.of("CBP", "GSD"), daysBefore(QUIET_DAY, 21), true);
		TodaysTwenty.Scored scored = TodaysTwenty.score(member, BOOST, QUIET_DAY);
		assertThat(scored.weeksSinceContact()).isEqualTo(3);
		assertThat(scored.baseScore()).isEqualTo(3 * 2 + 3);
		assertThat(scored.boostPoints()).isZero();
		assertThat(scored.priorityScore()).isEqualTo(9);
	}

	@Test
	void theWeeksSinceContactAreWholeWeeksCappedAtTwelveAndNeverContactedIsTwelve() {
		assertThat(TodaysTwenty.weeksSinceContact(daysBefore(QUIET_DAY, 6), QUIET_DAY)).isZero();
		assertThat(TodaysTwenty.weeksSinceContact(daysBefore(QUIET_DAY, 7), QUIET_DAY)).isEqualTo(1);
		assertThat(TodaysTwenty.weeksSinceContact(daysBefore(QUIET_DAY, 83), QUIET_DAY)).isEqualTo(11);
		assertThat(TodaysTwenty.weeksSinceContact(daysBefore(QUIET_DAY, 84), QUIET_DAY)).isEqualTo(12);
		assertThat(TodaysTwenty.weeksSinceContact(daysBefore(QUIET_DAY, 700), QUIET_DAY)).isEqualTo(12);
		assertThat(TodaysTwenty.weeksSinceContact(null, QUIET_DAY)).isEqualTo(12);
		// A contact after the reference date, as in a replay of an older date, counts as 0 weeks.
		assertThat(TodaysTwenty.weeksSinceContact(daysBefore(QUIET_DAY, -10), QUIET_DAY)).isZero();
	}

	@Test
	void theBoostAddsSixPerOpenGapOnTopAt29DaysAndNothingAt30Or31() {
		GoldenMember member = member("M-1", 3, List.of("CBP", "GSD"), null, true);
		for (int days : new int[] { 30, 31 }) {
			TodaysTwenty.Scored scored = TodaysTwenty.score(member, BOOST, YEAR_END.minusDays(days));
			assertThat(scored.boostPoints()).as("%s days", days).isZero();
			assertThat(scored.priorityScore()).as("%s days", days).isEqualTo(3 * 2 + 12);
		}
		TodaysTwenty.Scored boosted = TodaysTwenty.score(member, BOOST, YEAR_END.minusDays(29));
		assertThat(boosted.baseScore()).isEqualTo(3 * 2 + 12);
		assertThat(boosted.boostPoints()).isEqualTo(6 * 2);
		assertThat(boosted.priorityScore()).isEqualTo(30);
	}

	@Test
	void aMemberWithNoRiskTierCountsAsTierOne() {
		GoldenMember member = member("M-1", null, List.of("CBP", "GSD"), daysBefore(QUIET_DAY, 0), true);
		assertThat(TodaysTwenty.score(member, BOOST, QUIET_DAY).baseScore()).isEqualTo(2);
	}

	@Test
	void theFlagTurnsTheBoostOff() {
		TodaysTwenty.Boost off = new TodaysTwenty.Boost(false, 6, YEAR_END);
		GoldenMember member = member("M-1", 2, List.of("CBP", "GSD"), null, true);
		assertThat(off.appliesOn(YEAR_END.minusDays(5))).isFalse();
		assertThat(TodaysTwenty.score(member, off, YEAR_END.minusDays(5)).priorityScore()).isEqualTo(2 * 2 + 12);
	}

	@Test
	void theCutoffDateIsAnInputSoAPastSnapshotGetsItsOwnBoost() {
		TodaysTwenty.Boost lastYear = new TodaysTwenty.Boost(true, 6, LocalDate.parse("2025-12-31"));
		assertThat(lastYear.appliesOn(LocalDate.parse("2025-12-14"))).isTrue();
		assertThat(lastYear.appliesOn(LocalDate.parse("2026-12-14"))).isFalse();
		assertThat(lastYear.daysLeft(LocalDate.parse("2025-12-14"))).isEqualTo(17);
	}

	@Test
	void theBoostMovesAMemberWithMoreOpenGapsAheadNearTheYearEnd() {
		GoldenMember manyGaps = member("M-1", 1, List.of("BCS-E", "CBP", "GSD"), daysBefore(YEAR_END, 31), true);
		GoldenMember longQuiet = member("M-2", 1, List.of("CBP"), null, true);
		List<GoldenMember> members = List.of(manyGaps, longQuiet);
		// At 30 days: M-1 scores 3 + 0 weeks, M-2 scores 1 + 12 weeks. At 29 days: M-1 scores 3 + 18, M-2 scores 13 + 6.
		assertThat(TodaysTwenty.pick(members, BOOST, YEAR_END.minusDays(30)))
			.extracting(scored -> scored.member().goldenId())
			.containsExactly("M-2", "M-1");
		assertThat(TodaysTwenty.pick(members, BOOST, YEAR_END.minusDays(29)))
			.extracting(scored -> scored.member().goldenId())
			.containsExactly("M-1", "M-2");
	}

	@Test
	void aMemberWhoIsOffTheListIsNeverPickedEvenWithTheBoost() {
		List<TodaysTwenty.Scored> picked = TodaysTwenty.pick(List.of(member("M-1", 1, List.of("CBP"), null, true),
				member("M-2", 4, List.of("BCS-E", "CBP", "GSD"), null, false)), BOOST, YEAR_END.minusDays(5));
		assertThat(picked).extracting(scored -> scored.member().goldenId()).containsExactly("M-1");
	}

	@Test
	void aMemberCalledThisWeekOrWithAWrongNumberStaysInTheTwenty() {
		GoldenMember calledThisWeek = member("M-1", 2, List.of("CBP"), daysBefore(QUIET_DAY, 1), true);
		GoldenMember wrongNumber = new GoldenMember("M-2", "k|M-2", List.of("M-2"), "First", "Last", "F", 1970, "en",
				"(816) 555-0100", "Gomez L.", false, List.of("Gomez L."), 2, List.of("CBP"), daysBefore(QUIET_DAY, 30),
				"wrong_number", true, false, null, "active", true, null);
		List<TodaysTwenty.Scored> picked = TodaysTwenty.pick(List.of(calledThisWeek, wrongNumber), BOOST, QUIET_DAY);
		// The wrong number was 4 weeks ago, so it scores 2 + 4. The call of this week scores 2 + 0 and comes last.
		assertThat(picked).extracting(scored -> scored.member().goldenId()).containsExactly("M-2", "M-1");
		assertThat(picked.get(0).member().needsPhoneUpdate()).isTrue();
		assertThat(picked.get(1).weeksSinceContact()).isZero();
	}

	@Test
	void onlyTwentyAreReturnedWithTheHighestScoreFirstAndMemberKeyOnATie() {
		List<GoldenMember> members = new ArrayList<>();
		for (int i = 25; i >= 1; i--) {
			members.add(member("M-%02d".formatted(i), (i == 7) ? 4 : 1, List.of("CBP"), null, true));
		}
		List<TodaysTwenty.Scored> picked = TodaysTwenty.pick(members, BOOST, QUIET_DAY);
		assertThat(picked).hasSize(TodaysTwenty.SIZE);
		assertThat(picked.get(0).member().goldenId()).isEqualTo("M-07");
		assertThat(picked.get(0).priorityScore()).isEqualTo(4 + 12);
		assertThat(picked.get(1).member().goldenId()).isEqualTo("M-01");
		assertThat(picked.get(19).member().goldenId()).isEqualTo("M-20");
	}

}
