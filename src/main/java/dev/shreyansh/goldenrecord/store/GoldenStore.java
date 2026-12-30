package dev.shreyansh.goldenrecord.store;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import dev.shreyansh.goldenrecord.domain.GoldenMember;

/** Reads golden records. Every query takes the tenant first and filters on it. */
@Repository
public class GoldenStore {

	private static final RowMapper<GoldenMember> MAPPER = (rs, i) -> {
		OffsetDateTime contact = rs.getObject("last_contact_at", OffsetDateTime.class);
		return new GoldenMember(rs.getString("golden_id"), rs.getString("match_key"),
				split(rs.getString("source_keys"), ","), rs.getString("first_name"), rs.getString("last_name"),
				rs.getString("sex"), (Integer) rs.getObject("birth_year"), rs.getString("preferred_language"),
				rs.getString("phone"), rs.getString("care_manager"), rs.getBoolean("care_manager_conflict"),
				split(rs.getString("care_manager_candidates"), "\\|"), (Integer) rs.getObject("risk_tier"),
				split(rs.getString("open_gaps"), ","), (contact != null) ? contact.toInstant() : null,
				rs.getString("last_contact_outcome"), rs.getBoolean("needs_phone_update"), rs.getBoolean("opted_out"),
				rs.getString("opt_out_reason"), rs.getString("enrollment_status"), rs.getBoolean("on_outreach_list"),
				rs.getString("off_list_reason"));
	};

	private final JdbcTemplate jdbc;

	public GoldenStore(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	/** Finds the golden record behind any source member_key of this tenant. */
	public Optional<GoldenMember> findByAnyKey(String tenantId, String memberKey) {
		return this.jdbc.query("""
				select g.* from member_link l
				join golden_member g on g.tenant_id = l.tenant_id and g.golden_id = l.golden_id
				where l.tenant_id = ? and l.member_key = ?
				""", MAPPER, tenantId, memberKey).stream().findFirst();
	}

	/**
	 * Finds the members of a care manager. A member with a care-manager conflict has no single care manager
	 * and is found under each candidate. Both branches read the index on (tenant_id, care_manager).
	 */
	public List<GoldenMember> findByCareManager(String tenantId, String careManager) {
		return this.jdbc.query("""
				select * from golden_member
				where tenant_id = ? and (care_manager = ?
				    or (care_manager is null and ? = any(string_to_array(care_manager_candidates, '|'))))
				order by golden_id
				""", MAPPER, tenantId, careManager, careManager);
	}

	public List<Map<String, Object>> careManagers(String tenantId) {
		return this.jdbc.queryForList("""
				select manager as care_manager, count(*) as members,
				    count(*) filter (where on_outreach_list) as members_on_outreach_list
				from golden_member, unnest(string_to_array(care_manager_candidates, '|')) as manager
				where tenant_id = ? and care_manager_candidates <> ''
				group by manager order by manager
				""", tenantId);
	}

	private static List<String> split(String joined, String separator) {
		return (joined == null || joined.isEmpty()) ? List.of() : List.of(joined.split(separator));
	}

}
