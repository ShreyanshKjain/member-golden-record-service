package dev.shreyansh.goldenrecord.api;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import dev.shreyansh.goldenrecord.domain.GoldenMember;
import dev.shreyansh.goldenrecord.domain.OutreachOrder;
import dev.shreyansh.goldenrecord.store.GoldenStore;

/** The member API. A URL carries a member_key or a care manager's name, never a member's name or phone. */
@RestController
@RequestMapping("/v1")
public class MemberController {

	private static final Pattern MEMBER_KEY = Pattern.compile("[A-Za-z0-9._-]{1,64}");

	private final GoldenStore store;

	public MemberController(GoldenStore store) {
		this.store = store;
	}

	/** Member lookup by ID. Any source member_key finds its golden record. */
	@GetMapping("/members/{memberKey}")
	public Map<String, Object> lookup(@AuthenticationPrincipal Jwt jwt, @PathVariable("memberKey") String memberKey) {
		String tenantId = Tenant.of(jwt);
		if (!MEMBER_KEY.matcher(memberKey).matches()) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "member_key is malformed");
		}
		GoldenMember member = this.store.findByAnyKey(tenantId, memberKey)
			.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No such member in this tenant"));
		return MemberJson.of(member);
	}

	/** Search by care manager: every golden record of that care manager, listed or not. */
	@GetMapping("/members")
	public Map<String, Object> byCareManager(@AuthenticationPrincipal Jwt jwt,
			@RequestParam("care_manager") String careManager) {
		String tenantId = Tenant.of(jwt);
		List<GoldenMember> members = this.store.findByCareManager(tenantId, careManager);
		Map<String, Object> json = new LinkedHashMap<>();
		json.put("tenant_id", tenantId);
		json.put("care_manager", careManager);
		json.put("count", members.size());
		json.put("members", members.stream().map(MemberJson::of).toList());
		return json;
	}

	/** The prioritised outreach list of one care manager. */
	@GetMapping("/outreach-list")
	public Map<String, Object> outreachList(@AuthenticationPrincipal Jwt jwt,
			@RequestParam("care_manager") String careManager,
			@RequestParam(name = "limit", required = false) Integer limit) {
		String tenantId = Tenant.of(jwt);
		if (limit != null && limit < 1) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "limit must be 1 or more");
		}
		List<GoldenMember> ordered = OutreachOrder.order(this.store.findByCareManager(tenantId, careManager));
		int size = (limit != null) ? Math.min(limit, ordered.size()) : ordered.size();
		List<Map<String, Object>> rows = new ArrayList<>();
		for (int i = 0; i < size; i++) {
			Map<String, Object> row = new LinkedHashMap<>();
			row.put("rank", i + 1);
			row.putAll(MemberJson.of(ordered.get(i)));
			rows.add(row);
		}
		Map<String, Object> json = new LinkedHashMap<>();
		json.put("tenant_id", tenantId);
		json.put("care_manager", careManager);
		json.put("order", "most open gaps first, then member_key");
		json.put("total_on_list", ordered.size());
		json.put("count", rows.size());
		json.put("members", rows);
		return json;
	}

	/** The care managers of this tenant, with their member counts. */
	@GetMapping("/care-managers")
	public Map<String, Object> careManagers(@AuthenticationPrincipal Jwt jwt) {
		String tenantId = Tenant.of(jwt);
		Map<String, Object> json = new LinkedHashMap<>();
		json.put("tenant_id", tenantId);
		json.put("care_managers", this.store.careManagers(tenantId));
		return json;
	}

}
