package dev.shreyansh.goldenrecord.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SourceMemberTest {

	@Test
	void aRowAllowsContactOnlyWhenTheMemberIsActiveAndNotOptedOut() {
		assertThat(SourceMember.allowsContact("N", "active")).isTrue();
		assertThat(SourceMember.allowsContact("no", " Active ")).isTrue();
		assertThat(SourceMember.allowsContact("Y", "active")).isFalse();
		assertThat(SourceMember.allowsContact("", "active")).isFalse();
		assertThat(SourceMember.allowsContact(null, "active")).isFalse();
		assertThat(SourceMember.allowsContact("N", "deceased")).isFalse();
		assertThat(SourceMember.allowsContact("N", "pending")).isFalse();
		assertThat(SourceMember.allowsContact("N", null)).isFalse();
	}

}
