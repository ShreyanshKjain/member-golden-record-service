package dev.shreyansh.goldenrecord.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;

class ClaimTest {

	private static Claim version(String received, String note) {
		return new Claim("T-1", "CBP", LocalDate.parse("2026-12-15"), (received != null) ? LocalDate.parse(received) : null,
				note);
	}

	@Test
	void theVersionReceivedLaterIsTheNewerOne() {
		Claim first = version("2026-12-17", "closes_gap");
		Claim correction = version("2026-12-19", "informational");
		assertThat(Claim.VERSION_ORDER.compare(correction, first)).isPositive();
		assertThat(Claim.VERSION_ORDER.compare(first, correction)).isNegative();
		assertThat(first.key()).isEqualTo(correction.key());
	}

	@Test
	void theNoteSettlesATieAndAMissingDateIsTheOldest() {
		assertThat(Claim.VERSION_ORDER.compare(version("2026-12-17", "informational"), version("2026-12-17", "closes_gap")))
			.isPositive();
		assertThat(Claim.VERSION_ORDER.compare(version(null, "closes_gap"), version("2026-12-17", null))).isNegative();
		assertThat(Claim.VERSION_ORDER.compare(version(null, null), version(null, null))).isZero();
	}

}
