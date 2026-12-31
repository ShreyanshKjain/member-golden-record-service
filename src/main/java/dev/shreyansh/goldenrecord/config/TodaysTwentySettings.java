package dev.shreyansh.goldenrecord.config;

import java.time.LocalDate;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import dev.shreyansh.goldenrecord.domain.TodaysTwenty;

/**
 * The settings of "today's 20". Each one can be set by an environment variable, so the boost can be changed
 * or turned off without a code change.
 */
@Component
public class TodaysTwentySettings {

	private final LocalDate measureYearEnd;

	private final LocalDate asOf;

	private final boolean boostEnabled;

	private final int boostPerOpenGap;

	public TodaysTwentySettings(@Value("${app.todays20.measure-year-end}") String measureYearEnd,
			@Value("${app.todays20.as-of:}") String asOf,
			@Value("${app.todays20.boost-enabled:true}") boolean boostEnabled,
			@Value("${app.todays20.boost-per-open-gap:6}") int boostPerOpenGap) {
		this.measureYearEnd = LocalDate.parse(measureYearEnd.trim());
		this.asOf = asOf.isBlank() ? null : LocalDate.parse(asOf.trim());
		this.boostEnabled = boostEnabled;
		this.boostPerOpenGap = boostPerOpenGap;
	}

	/** The date that stands for "today" for the whole deployment, or null when none is set. */
	public LocalDate asOf() {
		return this.asOf;
	}

	/** The boost rule. A call may name its own cutoff date, for a snapshot of another measure year. */
	public TodaysTwenty.Boost boost(LocalDate measureYearEndOfTheCall) {
		return new TodaysTwenty.Boost(this.boostEnabled, this.boostPerOpenGap,
				(measureYearEndOfTheCall != null) ? measureYearEndOfTheCall : this.measureYearEnd);
	}

}
