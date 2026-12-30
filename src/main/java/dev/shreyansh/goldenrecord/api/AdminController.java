package dev.shreyansh.goldenrecord.api;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The status view: ingest runs and counts of one tenant. It shows numbers only, and no member data.
 * Without a token it shows the tenant of the bundled demo files. With a token it shows the token's tenant.
 * So no caller can list the other tenants.
 */
@RestController
public class AdminController {

	private final JdbcTemplate jdbc;

	private final String bundledTenant;

	public AdminController(JdbcTemplate jdbc, @Value("${app.bundled-tenant}") String bundledTenant) {
		this.jdbc = jdbc;
		this.bundledTenant = bundledTenant;
	}

	@GetMapping("/admin/status")
	public Map<String, Object> status(@AuthenticationPrincipal Jwt jwt) {
		String tenantId = (jwt != null) ? Tenant.of(jwt) : this.bundledTenant;
		Map<String, Object> tenant = new LinkedHashMap<>();
		tenant.put("tenant_id", tenantId);
		tenant.put("counts", counts(tenantId));
		tenant.put("recent_ingest_runs", this.jdbc.queryForList("""
				select id as run_id, source_file, record_type, status,
				    to_char(started_at at time zone 'utc', 'YYYY-MM-DD"T"HH24:MI:SS"Z"') as started_at,
				    to_char(finished_at at time zone 'utc', 'YYYY-MM-DD"T"HH24:MI:SS"Z"') as finished_at,
				    event_date::text as event_date, left(content_sha256, 12) as content_sha256_prefix,
				    rows_read, rows_inserted, rows_updated, rows_unchanged, rows_stale, rows_rejected,
				    golden_created, golden_updated, golden_removed
				from ingest_run where tenant_id = ? order by id desc limit 20
				""", tenantId));
		Map<String, Object> view = new LinkedHashMap<>();
		view.put("service", "member-golden-record-service");
		view.put("generated_at", Instant.now().toString());
		view.put("tenants", List.of(tenant));
		return view;
	}

	private Map<String, Object> counts(String tenantId) {
		Map<String, Object> counts = new LinkedHashMap<>();
		counts.put("ingest_runs", count("select count(*) from ingest_run where tenant_id = ?", tenantId));
		counts.put("source_member_rows", count("select count(*) from source_member where tenant_id = ?", tenantId));
		counts.put("claims", count("select count(*) from claim where tenant_id = ?", tenantId));
		counts.put("rejected_rows", count("select count(*) from rejected_record where tenant_id = ?", tenantId));
		counts.putAll(this.jdbc.queryForMap("""
				select count(*) as golden_members,
				    count(*) filter (where source_keys like '%,%') as golden_members_merged_from_two_keys,
				    count(*) filter (where on_outreach_list) as members_on_outreach_lists,
				    count(*) filter (where needs_phone_update and on_outreach_list) as listed_with_needs_phone_update,
				    count(*) filter (where opted_out) as opted_out,
				    count(*) filter (where care_manager_conflict) as care_manager_conflicts
				from golden_member where tenant_id = ?
				""", tenantId));
		counts.put("off_list_by_reason", byReason(
				"select off_list_reason, count(*) from golden_member where tenant_id = ? and not on_outreach_list group by 1 order by 1",
				tenantId));
		counts.put("opted_out_by_reason", byReason(
				"select opt_out_reason, count(*) from golden_member where tenant_id = ? and opted_out group by 1 order by 1",
				tenantId));
		return counts;
	}

	private long count(String sql, String tenantId) {
		Long value = this.jdbc.queryForObject(sql, Long.class, tenantId);
		return (value != null) ? value : 0;
	}

	private Map<String, Long> byReason(String sql, String tenantId) {
		Map<String, Long> byReason = new LinkedHashMap<>();
		this.jdbc.query(sql, (org.springframework.jdbc.core.RowCallbackHandler) rs -> byReason.put(rs.getString(1),
				rs.getLong(2)), tenantId);
		return byReason;
	}

}
