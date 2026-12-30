package dev.shreyansh.goldenrecord.domain;

import java.time.LocalDate;

/** One claim of the claims feed. serviceDate is its event time. */
public record Claim(String memberKey, String code, LocalDate serviceDate, LocalDate receivedDate, String note) {

	public boolean closesGap() {
		return "closes_gap".equals(this.note);
	}

}
