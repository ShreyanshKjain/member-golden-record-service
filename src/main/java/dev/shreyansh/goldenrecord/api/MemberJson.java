package dev.shreyansh.goldenrecord.api;

import java.util.LinkedHashMap;
import java.util.Map;

import dev.shreyansh.goldenrecord.domain.GoldenMember;

/** The JSON shape of a golden record. */
final class MemberJson {

	private MemberJson() {
	}

	static Map<String, Object> of(GoldenMember member) {
		Map<String, Object> json = new LinkedHashMap<>();
		json.put("member_key", member.goldenId());
		json.put("source_member_keys", member.sourceKeys());
		json.put("first_name", member.firstName());
		json.put("last_name", member.lastName());
		json.put("sex", member.sex());
		json.put("birth_year", member.birthYear());
		json.put("preferred_language", member.preferredLanguage());
		json.put("phone", member.phone());
		json.put("care_manager", member.careManager());
		json.put("care_manager_conflict", member.careManagerConflict());
		json.put("care_manager_candidates", member.careManagerCandidates());
		json.put("risk_tier", member.riskTier());
		json.put("open_gaps", member.openGaps());
		json.put("open_gap_count", member.openGapCount());
		json.put("last_contact_at", (member.lastContactAt() != null) ? member.lastContactAt().toString() : null);
		json.put("last_contact_outcome", member.lastContactOutcome());
		json.put("needs_phone_update", member.needsPhoneUpdate());
		json.put("opted_out", member.optedOut());
		json.put("opt_out_reason", member.optOutReason());
		json.put("enrollment_status", member.enrollmentStatus());
		json.put("on_outreach_list", member.onOutreachList());
		json.put("off_list_reason", member.offListReason());
		return json;
	}

}
