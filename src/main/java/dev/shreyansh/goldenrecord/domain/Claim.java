package dev.shreyansh.goldenrecord.domain;

import java.time.LocalDate;
import java.util.Comparator;

/** One claim of the claims feed. serviceDate is its event time. */
public record Claim(String memberKey, String code, LocalDate serviceDate, LocalDate receivedDate, String note) {

	/**
	 * Orders two versions of one claim. The version that was received later is the newer one,
	 * and the note settles a tie, so arrival order never decides.
	 */
	public static final Comparator<Claim> VERSION_ORDER = Comparator
		.<Claim, LocalDate>comparing(Claim::receivedDate, Comparator.nullsFirst(Comparator.<LocalDate>naturalOrder()))
		.thenComparing(Claim::note, Comparator.nullsFirst(Comparator.<String>naturalOrder()));

	public boolean closesGap() {
		return "closes_gap".equals(this.note);
	}

	/** What makes a claim one claim: the member, the code and the service date. */
	public String key() {
		return this.memberKey + "|" + this.code + "|" + this.serviceDate;
	}

}
