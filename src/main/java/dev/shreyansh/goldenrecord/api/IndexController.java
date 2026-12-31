package dev.shreyansh.goldenrecord.api;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** The index of the service: where the open views are, and what the member API offers. */
@RestController
public class IndexController {

	@GetMapping("/")
	public Map<String, Object> index() {
		Map<String, Object> index = new LinkedHashMap<>();
		index.put("service", "member-golden-record-service");
		index.put("health", "/health (same as /actuator/health/liveness)");
		index.put("readiness", "/ready (same as /actuator/health/readiness)");
		index.put("status_view", "/admin/status");
		index.put("metrics", "/metrics (same as /actuator/prometheus)");
		index.put("member_api",
				List.of("GET /v1/members/{member_key}", "GET /v1/members?care_manager={name}",
						"GET /v1/outreach-list?care_manager={name}&limit={n}",
						"GET /v1/todays-20?care_manager={name}&as_of={date}", "GET /v1/care-managers",
						"POST /v1/ingest/replay"));
		index.put("auth", "The member API needs the header 'Authorization: Bearer <JWT>'. The README has demo tokens.");
		return index;
	}

}
