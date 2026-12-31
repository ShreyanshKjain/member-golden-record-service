package dev.shreyansh.goldenrecord.api;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import dev.shreyansh.goldenrecord.config.TodaysTwentySettings;
import dev.shreyansh.goldenrecord.domain.GoldenMember;
import dev.shreyansh.goldenrecord.domain.TodaysTwenty;
import dev.shreyansh.goldenrecord.store.GoldenStore;

/**
 * "Today's 20": the 20 members one care manager calls first today, from that care manager's own panel.
 * It reads the same golden records as the outreach list and changes nothing. The outreach list keeps its order.
 * "Today" is an input. It is the as_of parameter, then the TODAYS20_AS_OF setting, then the snapshot date of
 * the tenant's newest export. It is never the wall clock, so a replay of a past snapshot gives the same 20.
 */
@RestController
@RequestMapping("/v1")
public class TodaysTwentyController {

	private final GoldenStore store;

	private final TodaysTwentySettings settings;

	public TodaysTwentyController(GoldenStore store, TodaysTwentySettings settings) {
		this.store = store;
		this.settings = settings;
	}

	@GetMapping("/todays-20")
	public Map<String, Object> todaysTwenty(@AuthenticationPrincipal Jwt jwt,
			@RequestParam("care_manager") String careManager,
			@RequestParam(name = "as_of", required = false) String asOf,
			@RequestParam(name = "measure_year_end", required = false) String measureYearEnd) {
		String tenantId = Tenant.of(jwt);
		LocalDate today;
		String todaySource;
		if (asOf != null) {
			today = date("as_of", asOf);
			todaySource = "as_of parameter";
		}
		else if (this.settings.asOf() != null) {
			today = this.settings.asOf();
			todaySource = "TODAYS20_AS_OF setting";
		}
		else {
			today = this.store.latestSnapshotDate(tenantId).orElse(null);
			todaySource = (today != null) ? "snapshot date of the newest export" : "none, the tenant has no data";
		}
		TodaysTwenty.Boost boost = this.settings
			.boost((measureYearEnd != null) ? date("measure_year_end", measureYearEnd) : null);
		List<GoldenMember> members = this.store.findByCareManager(tenantId, careManager);
		List<TodaysTwenty.Scored> picked = (today != null) ? TodaysTwenty.pick(members, boost, today) : List.of();
		List<Map<String, Object>> rows = new ArrayList<>();
		for (int i = 0; i < picked.size(); i++) {
			TodaysTwenty.Scored scored = picked.get(i);
			Map<String, Object> row = new LinkedHashMap<>();
			row.put("rank", i + 1);
			row.put("priority_score", scored.priorityScore());
			row.put("base_score", scored.baseScore());
			row.put("boost_points", scored.boostPoints());
			row.put("weeks_since_last_contact", scored.weeksSinceContact());
			row.putAll(MemberJson.of(scored.member()));
			rows.add(row);
		}
		Map<String, Object> json = new LinkedHashMap<>();
		json.put("tenant_id", tenantId);
		json.put("care_manager", careManager);
		json.put("as_of", (today != null) ? today.toString() : null);
		json.put("as_of_source", todaySource);
		json.put("measure_year_end", boost.measureYearEnd().toString());
		json.put("days_to_measure_year_end", (today != null) ? boost.daysLeft(today) : null);
		json.put("boost_enabled", boost.enabled());
		json.put("boost_applied", today != null && boost.appliesOn(today));
		json.put("boost_per_open_gap", boost.pointsPerOpenGap());
		json.put("score", "risk_tier x open gaps + weeks since the last contact (0 to 12, never contacted = 12),"
				+ " plus the boost per open gap when the measure year closes in under 30 days");
		json.put("order", "priority score first, then member_key");
		json.put("total_on_list", members.stream().filter(GoldenMember::onOutreachList).count());
		json.put("count", rows.size());
		json.put("members", rows);
		return json;
	}

	private static LocalDate date(String name, String value) {
		try {
			return LocalDate.parse(value.trim());
		}
		catch (DateTimeParseException ex) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, name + " must be a date such as 2026-12-31");
		}
	}

}
