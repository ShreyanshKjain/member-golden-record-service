package dev.shreyansh.goldenrecord.api;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import dev.shreyansh.goldenrecord.store.GoldenStore;

/**
 * The status view: ingest runs and counts of one tenant. It shows numbers only, and no member data.
 * Without a token it shows the tenant of the bundled demo files. With a token it shows the token's tenant.
 * So no caller can list the other tenants.
 */
@RestController
public class AdminController {

	private final GoldenStore store;

	private final String bundledTenant;

	public AdminController(GoldenStore store, @Value("${app.bundled-tenant}") String bundledTenant) {
		this.store = store;
		this.bundledTenant = bundledTenant;
	}

	@GetMapping("/admin/status")
	public Map<String, Object> status(@AuthenticationPrincipal Jwt jwt) {
		String tenantId = (jwt != null) ? Tenant.of(jwt) : this.bundledTenant;
		Map<String, Object> tenant = new LinkedHashMap<>();
		tenant.put("tenant_id", tenantId);
		tenant.put("counts", this.store.counts(tenantId));
		tenant.put("recent_ingest_runs", this.store.recentRuns(tenantId));
		Map<String, Object> view = new LinkedHashMap<>();
		view.put("service", "member-golden-record-service");
		view.put("generated_at", Instant.now().toString());
		view.put("tenants", List.of(tenant));
		return view;
	}

}
