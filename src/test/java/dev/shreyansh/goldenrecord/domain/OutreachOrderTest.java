package dev.shreyansh.goldenrecord.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

class OutreachOrderTest {

	private static GoldenMember member(String key, List<String> gaps, boolean onList) {
		return new GoldenMember(key, "k|" + key, List.of(key), "First", "Last", "F", 1970, "en", "(816) 555-0100",
				"Gomez L.", false, List.of("Gomez L."), 2, gaps, null, null, false, !onList, onList ? null : "said_so",
				"active", onList, onList ? null : "opted_out");
	}

	@Test
	void theMostOpenGapsComeFirst() {
		List<GoldenMember> ordered = OutreachOrder.order(List.of(member("M-1", List.of("CBP"), true),
				member("M-2", List.of("BCS-E", "CBP", "GSD"), true), member("M-3", List.of("CBP", "GSD"), true)));
		assertThat(ordered).extracting(GoldenMember::goldenId).containsExactly("M-2", "M-3", "M-1");
	}

	@Test
	void memberKeyBreaksATie() {
		List<GoldenMember> ordered = OutreachOrder.order(List.of(member("M-9", List.of("CBP"), true),
				member("M-1", List.of("GSD"), true), member("M-5", List.of("CBP"), true)));
		assertThat(ordered).extracting(GoldenMember::goldenId).containsExactly("M-1", "M-5", "M-9");
	}

	@Test
	void aMemberWhoIsOffTheListIsLeftOutEvenWithTheMostGaps() {
		List<GoldenMember> ordered = OutreachOrder.order(List.of(member("M-1", List.of("CBP"), true),
				member("M-2", List.of("BCS-E", "CBP", "GSD"), false)));
		assertThat(ordered).extracting(GoldenMember::goldenId).containsExactly("M-1");
	}

	@Test
	void theOrderIsTheSameOnEveryRun() {
		List<GoldenMember> members = List.of(member("M-3", List.of("CBP"), true), member("M-1", List.of("CBP"), true),
				member("M-2", List.of("CBP", "GSD"), true));
		assertThat(OutreachOrder.order(members)).isEqualTo(OutreachOrder.order(members.reversed()));
	}

}
