package dev.shreyansh.goldenrecord.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import dev.shreyansh.goldenrecord.domain.Claim;
import dev.shreyansh.goldenrecord.domain.GoldenMember;
import dev.shreyansh.goldenrecord.domain.MergeRules;
import dev.shreyansh.goldenrecord.domain.OutreachOrder;
import dev.shreyansh.goldenrecord.domain.SourceMember;

/** Runs the parser and the merge rules over the real export files, with no database. */
class BundledFilesTest {

	private static final List<SourceMember> ROWS = new ArrayList<>();

	private static final List<Claim> CLAIMS = new ArrayList<>();

	private static List<GoldenMember> golden;

	private static Map<String, GoldenMember> byId;

	@BeforeAll
	static void load() {
		int rejected = 0;
		for (String file : BundledExports.FILES) {
			Map<String, Object> root = ExportParser.root(BundledExports.read(file));
			if (ExportParser.isMemberPage(root)) {
				ExportParser.MemberPage page = ExportParser.parseMembers(root);
				ROWS.addAll(page.rows());
				rejected += page.rejected().size();
			}
			else {
				ExportParser.ClaimFeed feed = ExportParser.parseClaims(root);
				CLAIMS.addAll(feed.rows());
				rejected += feed.rejected().size();
			}
		}
		assertThat(rejected).isZero();
		golden = MergeRules.merge(ROWS, CLAIMS);
		byId = golden.stream().collect(Collectors.toMap(GoldenMember::goldenId, Function.identity()));
	}

	@Test
	void theFilesHold115MemberRowsAnd8Claims() {
		assertThat(ROWS).hasSize(115);
		assertThat(CLAIMS).hasSize(8);
	}

	@Test
	void threePairsMergeSo115RowsBecome112GoldenRecords() {
		assertThat(golden).hasSize(112);
		assertThat(golden.stream().filter(member -> member.sourceKeys().size() == 2).map(GoldenMember::goldenId))
			.containsExactlyInAnyOrder("SYN-M-063957", "SYN-M-056059", "SYN-M-182186");
	}

	@Test
	void seventySevenMembersAreOnOutreachLists() {
		assertThat(golden.stream().filter(GoldenMember::onOutreachList)).hasSize(77);
		Map<String, Long> perManager = golden.stream()
			.filter(GoldenMember::onOutreachList)
			.collect(Collectors.groupingBy(GoldenMember::careManager, Collectors.counting()));
		assertThat(perManager).containsOnly(Map.entry("Alvarez R.", 13L), Map.entry("Chandra P.", 16L),
				Map.entry("Engström K.", 10L), Map.entry("Farouk S.", 11L), Map.entry("Gomez L.", 14L),
				Map.entry("Jackson D.", 13L));
	}

	@Test
	void theMembersOffTheListsAreCountedByTheirFirstFailingCheck() {
		Map<String, Long> reasons = golden.stream()
			.filter(member -> !member.onOutreachList())
			.collect(Collectors.groupingBy(GoldenMember::offListReason, Collectors.counting()));
		assertThat(reasons).containsOnly(Map.entry("not_active", 4L), Map.entry("opted_out", 30L),
				Map.entry("care_manager_conflict", 1L));
	}

	@Test
	void thirtyOneMembersAreOptedOutAndTwentyFiveOfThemOnlyByABlank() {
		assertThat(golden.stream().filter(GoldenMember::optedOut)).hasSize(31);
		assertThat(golden.stream().filter(member -> "blank".equals(member.optOutReason()))).hasSize(25);
		assertThat(golden.stream().filter(member -> "said_so".equals(member.optOutReason()))).hasSize(6);
	}

	@Test
	void theDeceasedMemberWithThreeGapsIsOnNoList() {
		GoldenMember member = byId.get("SYN-M-232831");
		assertThat(member.enrollmentStatus()).isEqualTo("deceased");
		assertThat(member.openGaps()).hasSize(3);
		assertThat(member.onOutreachList()).isFalse();
	}

	@Test
	void thePairWithTwoCareManagersIsHeldOffAllLists() {
		GoldenMember member = byId.get("SYN-M-182186");
		assertThat(member.sourceKeys()).containsExactly("SYN-M-182186", "SYN-M-815779");
		assertThat(member.careManagerCandidates()).containsExactly("Alvarez R.", "Jackson D.");
		assertThat(member.openGaps()).containsExactly("BCS-E", "GSD");
		assertThat(member.offListReason()).isEqualTo("care_manager_conflict");
	}

	@Test
	void aClaimOnTheNicknameKeyStaysWithTheGoldenRecord() {
		GoldenMember member = byId.get("SYN-M-056059");
		assertThat(member.sourceKeys()).containsExactly("SYN-M-056059", "SYN-M-781898");
		assertThat(member.onOutreachList()).isTrue();
	}

	@Test
	void aClosingClaimRemovesTheGap() {
		assertThat(byId.get("SYN-M-989497").openGaps()).containsExactly("GSD");
	}

	@Test
	void nineListedMembersCarryTheWrongNumberFlag() {
		assertThat(golden.stream().filter(member -> member.onOutreachList() && member.needsPhoneUpdate())).hasSize(9);
	}

	@Test
	void listedMembersHaveOneTwoOrThreeOpenGaps() {
		Map<Integer, Long> byGaps = OutreachOrder.order(golden)
			.stream()
			.collect(Collectors.groupingBy(GoldenMember::openGapCount, Collectors.counting()));
		assertThat(byGaps).containsOnly(Map.entry(1, 42L), Map.entry(2, 28L), Map.entry(3, 7L));
	}

	@Test
	void theOrderOfTheRowsAndClaimsDoesNotChangeTheGoldenRecords() {
		List<SourceMember> twice = new ArrayList<>(ROWS);
		assertThat(MergeRules.merge(twice.reversed(), CLAIMS.reversed())).isEqualTo(golden);
	}

}
