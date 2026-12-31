package dev.shreyansh.goldenrecord.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

/**
 * "Today's 20": the members a care manager calls first today. Pure code: "today" is an input and is never read
 * from the clock, so a replay of a past snapshot gives the same 20 every time.
 *
 * The score is risk_tier times open gaps, plus the weeks since the last logged contact (0 to 12).
 * When the measure year closes in under 30 days, each open gap adds 6 more.
 */
public final class TodaysTwenty {

	public static final int SIZE = 20;

	/** The boost applies when the measure year closes in under this many days. */
	public static final int BOOST_WINDOW_DAYS = 30;

	/** The weeks since the last contact count up to this many. A member who was never contacted counts as this many. */
	public static final int MAX_CONTACT_WEEKS = 12;

	/** The measure-year-end boost. enabled is the feature flag, and measureYearEnd is the cutoff date. */
	public record Boost(boolean enabled, int pointsPerOpenGap, LocalDate measureYearEnd) {

		/** The calendar days from asOf to the cutoff date. It is negative once the year has closed. */
		public long daysLeft(LocalDate asOf) {
			return ChronoUnit.DAYS.between(asOf, this.measureYearEnd);
		}

		/** True when the flag is on and 0 to 29 days are left. 30 days is not under 30, so it gets no boost. */
		public boolean appliesOn(LocalDate asOf) {
			long days = daysLeft(asOf);
			return this.enabled && days >= 0 && days < BOOST_WINDOW_DAYS;
		}

	}

	/** A member with the parts of its score. */
	public record Scored(GoldenMember member, int weeksSinceContact, int baseScore, int boostPoints) {

		public int priorityScore() {
			return this.baseScore + this.boostPoints;
		}

	}

	/** The highest score first, then member_key so that ties never move. */
	private static final Comparator<Scored> ORDER = Comparator.comparingInt(Scored::priorityScore)
		.reversed()
		.thenComparing(scored -> scored.member().goldenId());

	private TodaysTwenty() {
	}

	public static Scored score(GoldenMember member, Boost boost, LocalDate asOf) {
		int openGaps = member.openGapCount();
		// A member with no risk tier counts as tier 1, the lowest.
		int riskTier = (member.riskTier() != null) ? member.riskTier() : 1;
		int weeks = weeksSinceContact(member.lastContactAt(), asOf);
		int boostPoints = boost.appliesOn(asOf) ? boost.pointsPerOpenGap() * openGaps : 0;
		return new Scored(member, weeks, riskTier * openGaps + weeks, boostPoints);
	}

	/** The whole weeks from the last logged contact to asOf, from 0 to 12. Never contacted counts as 12. */
	static int weeksSinceContact(Instant lastContactAt, LocalDate asOf) {
		if (lastContactAt == null) {
			return MAX_CONTACT_WEEKS;
		}
		long days = ChronoUnit.DAYS.between(lastContactAt.atZone(ZoneOffset.UTC).toLocalDate(), asOf);
		return (int) Math.max(0, Math.min(MAX_CONTACT_WEEKS, days / 7));
	}

	/**
	 * Keeps only the members who may be contacted, scores them, and returns the first 20.
	 * The consent and status checks run before the score, so a boost can never bring a member back.
	 */
	public static List<Scored> pick(Collection<GoldenMember> members, Boost boost, LocalDate asOf) {
		return members.stream()
			.filter(GoldenMember::onOutreachList)
			.map(member -> score(member, boost, asOf))
			.sorted(ORDER)
			.limit(SIZE)
			.toList();
	}

}
