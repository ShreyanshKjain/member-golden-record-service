package dev.shreyansh.goldenrecord.store;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import dev.shreyansh.goldenrecord.domain.Claim;
import dev.shreyansh.goldenrecord.domain.GoldenMember;
import dev.shreyansh.goldenrecord.domain.SourceMember;

/** All SQL of the service is here. Every statement on member data takes the tenant first and filters on it. */
@Repository
public class GoldenStore {

	/** What is stored for one member_key: enough to decide whether an incoming row replaces it. */
	public record StoredMember(LocalDate eventDate, String rowHash, boolean allowsContact) {
	}

	private static final String UPSERT_SOURCE_MEMBER = """
			insert into source_member (tenant_id, member_key, event_date, row_hash, match_key, first_name, last_name,
			    sex, birth_year, preferred_language, phone, care_manager, risk_tier, open_gaps, last_contact_at,
			    last_contact_outcome, opt_out_raw, enrollment_status, last_run_id)
			values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
			on conflict (tenant_id, member_key) do update set
			    event_date = excluded.event_date, row_hash = excluded.row_hash, match_key = excluded.match_key,
			    first_name = excluded.first_name, last_name = excluded.last_name, sex = excluded.sex,
			    birth_year = excluded.birth_year, preferred_language = excluded.preferred_language,
			    phone = excluded.phone, care_manager = excluded.care_manager, risk_tier = excluded.risk_tier,
			    open_gaps = excluded.open_gaps, last_contact_at = excluded.last_contact_at,
			    last_contact_outcome = excluded.last_contact_outcome, opt_out_raw = excluded.opt_out_raw,
			    enrollment_status = excluded.enrollment_status, last_run_id = excluded.last_run_id
			""";

	private static final String UPSERT_CLAIM = """
			insert into claim (tenant_id, member_key, code, service_date, received_date, note, last_run_id)
			values (?, ?, ?, ?, ?, ?, ?)
			on conflict (tenant_id, member_key, code, service_date) do update set
			    received_date = excluded.received_date, note = excluded.note, last_run_id = excluded.last_run_id
			""";

	/** A dead letter is stored once per file content and row number, so a replay adds none. */
	private static final String INSERT_REJECTED = """
			insert into rejected_record (run_id, tenant_id, row_number, member_key, reason)
			select ?::bigint, ?::text, ?::integer, ?::text, ?::text
			where not exists (
			    select 1 from rejected_record r join ingest_run i on i.id = r.run_id
			    where r.tenant_id = ? and i.content_sha256 = ? and r.row_number = ?)
			""";

	private static final String UPSERT_GOLDEN = """
			insert into golden_member (tenant_id, golden_id, row_hash, match_key, source_keys, first_name, last_name,
			    sex, birth_year, preferred_language, phone, care_manager, care_manager_conflict,
			    care_manager_candidates, risk_tier, open_gaps, open_gap_count, last_contact_at, last_contact_outcome,
			    needs_phone_update, opted_out, opt_out_reason, enrollment_status, on_outreach_list, off_list_reason)
			values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
			on conflict (tenant_id, golden_id) do update set
			    row_hash = excluded.row_hash, match_key = excluded.match_key, source_keys = excluded.source_keys,
			    first_name = excluded.first_name, last_name = excluded.last_name, sex = excluded.sex,
			    birth_year = excluded.birth_year, preferred_language = excluded.preferred_language,
			    phone = excluded.phone, care_manager = excluded.care_manager,
			    care_manager_conflict = excluded.care_manager_conflict,
			    care_manager_candidates = excluded.care_manager_candidates, risk_tier = excluded.risk_tier,
			    open_gaps = excluded.open_gaps, open_gap_count = excluded.open_gap_count,
			    last_contact_at = excluded.last_contact_at, last_contact_outcome = excluded.last_contact_outcome,
			    needs_phone_update = excluded.needs_phone_update, opted_out = excluded.opted_out,
			    opt_out_reason = excluded.opt_out_reason, enrollment_status = excluded.enrollment_status,
			    on_outreach_list = excluded.on_outreach_list, off_list_reason = excluded.off_list_reason
			""";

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

	/** The snapshot date of the tenant's newest member export. It stands for "today" when a call names no date. */
	public Optional<LocalDate> latestSnapshotDate(String tenantId) {
		return Optional.ofNullable(this.jdbc
			.queryForObject("select max(event_date) from source_member where tenant_id = ?", LocalDate.class, tenantId));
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

	/** One ingest at a time per tenant. The lock ends with the transaction. */
	public void lockTenant(String tenantId) {
		this.jdbc.query("select pg_advisory_xact_lock(hashtext(?))", (ResultSetExtractor<Void>) rs -> null, tenantId);
	}

	public long startRun(String tenantId, String sourceFile, String recordType, String sha) {
		return this.jdbc.queryForObject("""
				insert into ingest_run (tenant_id, source_file, record_type, content_sha256)
				values (?, ?, ?, ?) returning id
				""", Long.class, tenantId, sourceFile, recordType, sha);
	}

	public void setRunEventDate(long runId, LocalDate eventDate) {
		this.jdbc.update("update ingest_run set event_date = ? where id = ?", eventDate, runId);
	}

	/** counts: read, inserted, updated, unchanged, stale, rejected. golden: created, updated, removed. */
	public void finishRun(long runId, int[] counts, int[] golden) {
		this.jdbc.update("""
				update ingest_run set status = 'succeeded', finished_at = now(), rows_read = ?,
				    rows_inserted = ?, rows_updated = ?, rows_unchanged = ?, rows_stale = ?, rows_rejected = ?,
				    golden_created = ?, golden_updated = ?, golden_removed = ?
				where id = ?
				""", counts[0], counts[1], counts[2], counts[3], counts[4], counts[5], golden[0], golden[1], golden[2],
				runId);
	}

	public void failRun(long runId) {
		this.jdbc.update("update ingest_run set status = 'failed', finished_at = now() where id = ?", runId);
	}

	public Map<String, StoredMember> storedMembers(String tenantId) {
		Map<String, StoredMember> stored = new HashMap<>();
		this.jdbc.query(
				"select member_key, event_date, row_hash, opt_out_raw, enrollment_status"
						+ " from source_member where tenant_id = ?",
				(RowCallbackHandler) rs -> stored.put(rs.getString(1), new StoredMember(rs.getObject(2, LocalDate.class),
						rs.getString(3), SourceMember.allowsContact(rs.getString(4), rs.getString(5)))),
				tenantId);
		return stored;
	}

	public void upsertSourceMember(String tenantId, SourceMember row, String hash, long runId) {
		this.jdbc.update(UPSERT_SOURCE_MEMBER, tenantId, row.memberKey(), row.eventDate(), hash, row.matchKey(),
				row.firstName(), row.lastName(), row.sex(), row.birthYear(), row.preferredLanguage(), row.phone(),
				row.careManager(), row.riskTier(), String.join(",", row.openGaps()), time(row.lastContactAt()),
				row.lastContactOutcome(), row.optOutRaw(), row.enrollmentStatus(), runId);
	}

	public List<SourceMember> sourceMembers(String tenantId) {
		return this.jdbc.query("""
				select member_key, event_date, first_name, last_name, sex, birth_year, preferred_language, phone,
				    care_manager, risk_tier, open_gaps, last_contact_at, last_contact_outcome, opt_out_raw,
				    enrollment_status
				from source_member where tenant_id = ?
				""", (rs, i) -> {
			OffsetDateTime contact = rs.getObject(12, OffsetDateTime.class);
			return new SourceMember(rs.getString(1), rs.getObject(2, LocalDate.class), rs.getString(3),
					rs.getString(4), rs.getString(5), (Integer) rs.getObject(6), rs.getString(7), rs.getString(8),
					rs.getString(9), (Integer) rs.getObject(10), split(rs.getString(11), ","),
					(contact != null) ? contact.toInstant() : null, rs.getString(13), rs.getString(14),
					rs.getString(15));
		}, tenantId);
	}

	public List<Claim> claims(String tenantId) {
		return this.jdbc.query(
				"select member_key, code, service_date, received_date, note from claim where tenant_id = ?",
				(rs, i) -> new Claim(rs.getString(1), rs.getString(2), rs.getObject(3, LocalDate.class),
						rs.getObject(4, LocalDate.class), rs.getString(5)),
				tenantId);
	}

	public void upsertClaim(String tenantId, Claim claim, long runId) {
		this.jdbc.update(UPSERT_CLAIM, tenantId, claim.memberKey(), claim.code(), claim.serviceDate(),
				claim.receivedDate(), claim.note(), runId);
	}

	public void insertRejected(long runId, String tenantId, String sha, int rowNumber, String memberKey,
			String reason) {
		this.jdbc.update(INSERT_REJECTED, runId, tenantId, rowNumber, memberKey, reason, tenantId, sha, rowNumber);
	}

	public Map<String, String> goldenHashes(String tenantId) {
		Map<String, String> stored = new HashMap<>();
		this.jdbc.query("select golden_id, row_hash from golden_member where tenant_id = ?",
				(RowCallbackHandler) rs -> stored.put(rs.getString(1), rs.getString(2)), tenantId);
		return stored;
	}

	public void upsertGolden(String tenantId, GoldenMember member, String hash) {
		this.jdbc.update(UPSERT_GOLDEN, tenantId, member.goldenId(), hash, member.matchKey(),
				String.join(",", member.sourceKeys()), member.firstName(), member.lastName(), member.sex(),
				member.birthYear(), member.preferredLanguage(), member.phone(), member.careManager(),
				member.careManagerConflict(), String.join("|", member.careManagerCandidates()), member.riskTier(),
				String.join(",", member.openGaps()), member.openGapCount(), time(member.lastContactAt()),
				member.lastContactOutcome(), member.needsPhoneUpdate(), member.optedOut(), member.optOutReason(),
				member.enrollmentStatus(), member.onOutreachList(), member.offListReason());
	}

	public int deleteGolden(String tenantId, String goldenId) {
		return this.jdbc.update("delete from golden_member where tenant_id = ? and golden_id = ?", tenantId, goldenId);
	}

	/** Any source member_key leads to its golden record. */
	public void replaceLinks(String tenantId, List<GoldenMember> golden) {
		this.jdbc.update("delete from member_link where tenant_id = ?", tenantId);
		List<Object[]> links = new ArrayList<>();
		for (GoldenMember member : golden) {
			for (String key : member.sourceKeys()) {
				links.add(new Object[] { tenantId, key, member.goldenId() });
			}
		}
		this.jdbc.batchUpdate("insert into member_link (tenant_id, member_key, golden_id) values (?, ?, ?)", links);
	}

	/** The last 20 ingest runs of the tenant, for the status view. */
	public List<Map<String, Object>> recentRuns(String tenantId) {
		return this.jdbc.queryForList("""
				select id as run_id, source_file, record_type, status,
				    to_char(started_at at time zone 'utc', 'YYYY-MM-DD"T"HH24:MI:SS"Z"') as started_at,
				    to_char(finished_at at time zone 'utc', 'YYYY-MM-DD"T"HH24:MI:SS"Z"') as finished_at,
				    event_date::text as event_date, left(content_sha256, 12) as content_sha256_prefix,
				    rows_read, rows_inserted, rows_updated, rows_unchanged, rows_stale, rows_rejected,
				    golden_created, golden_updated, golden_removed
				from ingest_run where tenant_id = ? order by id desc limit 20
				""", tenantId);
	}

	/** The counts of the tenant, for the status view. */
	public Map<String, Object> counts(String tenantId) {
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

	private static OffsetDateTime time(Instant instant) {
		return (instant == null) ? null : OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
	}

	private static List<String> split(String joined, String separator) {
		return (joined == null || joined.isEmpty()) ? List.of() : List.of(joined.split(separator));
	}

}
