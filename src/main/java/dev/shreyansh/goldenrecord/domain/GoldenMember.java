package dev.shreyansh.goldenrecord.domain;

import java.time.Instant;
import java.util.List;

/** One trusted record per person, merged from one or more source rows. */
public record GoldenMember(String goldenId, String matchKey, List<String> sourceKeys, String firstName,
		String lastName, String sex, Integer birthYear, String preferredLanguage, String phone, String careManager,
		boolean careManagerConflict, List<String> careManagerCandidates, Integer riskTier, List<String> openGaps,
		Instant lastContactAt, String lastContactOutcome, boolean needsPhoneUpdate, boolean optedOut,
		String optOutReason, String enrollmentStatus, boolean onOutreachList, String offListReason) {

	public int openGapCount() {
		return this.openGaps.size();
	}

	/** A hash of the whole record, used to see whether a rebuild changed it. */
	public String rowHash() {
		return SourceMember.Hashes.sha256(String.join("\u001f", this.goldenId, this.matchKey,
				String.join(",", this.sourceKeys), text(this.firstName), text(this.lastName), text(this.sex),
				text(this.birthYear), text(this.preferredLanguage), text(this.phone), text(this.careManager),
				text(this.careManagerConflict), String.join(",", this.careManagerCandidates), text(this.riskTier),
				String.join(",", this.openGaps), text(this.lastContactAt), text(this.lastContactOutcome),
				text(this.needsPhoneUpdate), text(this.optedOut), text(this.optOutReason),
				text(this.enrollmentStatus), text(this.onOutreachList), text(this.offListReason)));
	}

	private static String text(Object value) {
		return (value == null) ? "\u0000" : value.toString();
	}

}
