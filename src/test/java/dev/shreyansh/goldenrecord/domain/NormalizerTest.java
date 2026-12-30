package dev.shreyansh.goldenrecord.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class NormalizerTest {

	@Test
	void onlyNNoAndZeroMeanNotOptedOut() {
		for (String raw : new String[] { "N", "no", "0", " n ", "NO" }) {
			assertThat(Normalizer.optOut(raw).optedOut()).as(raw).isFalse();
		}
	}

	@Test
	void yYesAndTrueMeanOptedOut() {
		for (String raw : new String[] { "Y", "yes", "TRUE" }) {
			assertThat(Normalizer.optOut(raw)).as(raw).isEqualTo(Normalizer.OptOut.SAID_SO);
		}
	}

	@Test
	void blankCountsAsOptedOut() {
		assertThat(Normalizer.optOut("")).isEqualTo(Normalizer.OptOut.BLANK);
		assertThat(Normalizer.optOut(null)).isEqualTo(Normalizer.OptOut.BLANK);
		assertThat(Normalizer.optOut("   ").optedOut()).isTrue();
	}

	@Test
	void unknownValueCountsAsOptedOut() {
		assertThat(Normalizer.optOut("maybe")).isEqualTo(Normalizer.OptOut.UNREADABLE);
		assertThat(Normalizer.optOut("maybe").optedOut()).isTrue();
	}

	@Test
	void matchKeyIgnoresCaseSpacesAndPhoneFormat() {
		assertThat(Normalizer.matchKey("K1", " Fairweather ", 1973, "(816) 555-0167"))
			.isEqualTo(Normalizer.matchKey("K2", "FAIRWEATHER", 1973, "816-555-0167"));
	}

	@Test
	void rowWithoutPhoneOrBirthYearNeverMerges() {
		assertThat(Normalizer.matchKey("K1", "Ashby", 1969, "")).isEqualTo("solo|K1");
		assertThat(Normalizer.matchKey("K2", "Ashby", null, "(816) 555-0150")).isEqualTo("solo|K2");
	}

}
