package dev.shreyansh.goldenrecord.ingest;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import dev.shreyansh.goldenrecord.domain.Claim;
import dev.shreyansh.goldenrecord.domain.GoldenMember;
import dev.shreyansh.goldenrecord.domain.MergeRules;
import dev.shreyansh.goldenrecord.domain.SourceMember;
import io.micrometer.core.instrument.MeterRegistry;

/**
 * Loads one export file for one tenant, then rebuilds that tenant's golden records.
 * A replay of the same file changes nothing: a source row is keyed by tenant and member_key,
 * the newest event date wins, and a golden record is rewritten only when its content changed.
 */
@Service
public class IngestService {

	private static final Logger log = LoggerFactory.getLogger(IngestService.class);

	/** What one ingest run did. */
	public record RunSummary(long runId, String tenantId, String sourceFile, String recordType, String status,
			int rowsRead, int rowsInserted, int rowsUpdated, int rowsUnchanged, int rowsStale, int rowsRejected,
			int goldenCreated, int goldenUpdated, int goldenRemoved) {
	}

	/** What is stored for one member_key: enough to decide whether an incoming row replaces it. */
	private record Stored(LocalDate eventDate, String rowHash, boolean allowsContact) {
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

	private final JdbcTemplate jdbc;

	private final TransactionTemplate transaction;

	private final MeterRegistry meters;

	private final AtomicLong lastSuccessEpochSeconds = new AtomicLong();

	public IngestService(JdbcTemplate jdbc, PlatformTransactionManager transactionManager, MeterRegistry meters) {
		this.jdbc = jdbc;
		this.transaction = new TransactionTemplate(transactionManager);
		this.meters = meters;
		// Ingest lag in seconds is the current time minus this value.
		meters.gauge("golden.ingest.last.success.epoch.seconds", this.lastSuccessEpochSeconds);
	}

	public RunSummary ingest(String tenantId, String sourceFile, String json) {
		String sha = SourceMember.Hashes.sha256(json);
		Map<String, Object> root;
		try {
			root = ExportParser.root(json);
		}
		catch (RuntimeException ex) {
			long runId = startRun(tenantId, sourceFile, "unknown", sha, null);
			return fail(runId, tenantId, sourceFile, "unknown", ex);
		}
		boolean members = ExportParser.isMemberPage(root);
		String recordType = members ? "members" : "claims";
		long runId = startRun(tenantId, sourceFile, recordType, sha, null);
		try {
			RunSummary summary = this.transaction.execute(status -> {
				// One ingest at a time per tenant.
				this.jdbc.query("select pg_advisory_xact_lock(hashtext(?))", (ResultSetExtractor<Void>) rs -> null,
						tenantId);
				int[] counts = members ? loadMembers(tenantId, runId, sha, root)
						: loadClaims(tenantId, runId, sha, root);
				int[] golden = rebuildGolden(tenantId);
				this.jdbc.update("""
						update ingest_run set status = 'succeeded', finished_at = now(), rows_read = ?,
						    rows_inserted = ?, rows_updated = ?, rows_unchanged = ?, rows_stale = ?, rows_rejected = ?,
						    golden_created = ?, golden_updated = ?, golden_removed = ?
						where id = ?
						""", counts[0], counts[1], counts[2], counts[3], counts[4], counts[5], golden[0], golden[1],
						golden[2], runId);
				return new RunSummary(runId, tenantId, sourceFile, recordType, "succeeded", counts[0], counts[1],
						counts[2], counts[3], counts[4], counts[5], golden[0], golden[1], golden[2]);
			});
			count("inserted", summary.rowsInserted());
			count("updated", summary.rowsUpdated());
			count("unchanged", summary.rowsUnchanged());
			count("stale", summary.rowsStale());
			count("rejected", summary.rowsRejected());
			this.lastSuccessEpochSeconds.set(Instant.now().getEpochSecond());
			log.info(
					"ingest finished tenant={} file={} run={} read={} inserted={} updated={} unchanged={} stale={} rejected={} goldenCreated={} goldenUpdated={} goldenRemoved={}",
					tenantId, sourceFile, runId, summary.rowsRead(), summary.rowsInserted(), summary.rowsUpdated(),
					summary.rowsUnchanged(), summary.rowsStale(), summary.rowsRejected(), summary.goldenCreated(),
					summary.goldenUpdated(), summary.goldenRemoved());
			return summary;
		}
		catch (RuntimeException ex) {
			return fail(runId, tenantId, sourceFile, recordType, ex);
		}
	}

	private void count(String result, int amount) {
		this.meters.counter("golden.ingest.rows", "result", result).increment(amount);
	}

	private long startRun(String tenantId, String sourceFile, String recordType, String sha, LocalDate eventDate) {
		return this.jdbc.queryForObject("""
				insert into ingest_run (tenant_id, source_file, record_type, content_sha256, event_date)
				values (?, ?, ?, ?, ?) returning id
				""", Long.class, tenantId, sourceFile, recordType, sha, eventDate);
	}

	private RunSummary fail(long runId, String tenantId, String sourceFile, String recordType, RuntimeException ex) {
		this.jdbc.update("update ingest_run set status = 'failed', finished_at = now() where id = ?", runId);
		this.meters.counter("golden.ingest.failed.runs").increment();
		// The error text can quote the file, so only the error type is logged.
		log.warn("ingest failed tenant={} file={} run={} error={}", tenantId, sourceFile, runId,
				ex.getClass().getSimpleName());
		return new RunSummary(runId, tenantId, sourceFile, recordType, "failed", 0, 0, 0, 0, 0, 0, 0, 0, 0);
	}

	/** Returns read, inserted, updated, unchanged, stale, rejected. */
	private int[] loadMembers(String tenantId, long runId, String sha, Map<String, Object> root) {
		ExportParser.MemberPage page = ExportParser.parseMembers(root);
		this.jdbc.update("update ingest_run set event_date = ? where id = ?", page.snapshotDate(), runId);
		Map<String, Stored> stored = new HashMap<>();
		this.jdbc.query(
				"select member_key, event_date, row_hash, opt_out_raw, enrollment_status"
						+ " from source_member where tenant_id = ?",
				(RowCallbackHandler) rs -> stored.put(rs.getString(1), new Stored(rs.getObject(2, LocalDate.class),
						rs.getString(3), SourceMember.allowsContact(rs.getString(4), rs.getString(5)))),
				tenantId);
		int inserted = 0;
		int updated = 0;
		int unchanged = 0;
		int stale = 0;
		for (SourceMember row : page.rows()) {
			String hash = row.rowHash();
			Stored old = stored.get(row.memberKey());
			if (old == null) {
				inserted++;
			}
			else if (row.eventDate().isBefore(old.eventDate())) {
				// An older export never overwrites a newer one.
				stale++;
				continue;
			}
			else if (hash.equals(old.rowHash())) {
				unchanged++;
				if (row.eventDate().isEqual(old.eventDate())) {
					continue;
				}
				// The same content in a newer export: only the stored event date moves forward.
			}
			else if (row.eventDate().isEqual(old.eventDate()) && !winsTie(row, hash, old)) {
				stale++;
				continue;
			}
			else {
				updated++;
			}
			this.jdbc.update(UPSERT_SOURCE_MEMBER, tenantId, row.memberKey(), row.eventDate(), hash, row.matchKey(),
					row.firstName(), row.lastName(), row.sex(), row.birthYear(), row.preferredLanguage(), row.phone(),
					row.careManager(), row.riskTier(), String.join(",", row.openGaps()), time(row.lastContactAt()),
					row.lastContactOutcome(), row.optOutRaw(), row.enrollmentStatus(), runId);
			stored.put(row.memberKey(), new Stored(row.eventDate(), hash, row.allowsContact()));
		}
		reject(tenantId, runId, sha, page.rejected());
		return new int[] { page.rowsRead(), inserted, updated, unchanged, stale, page.rejected().size() };
	}

	/**
	 * Two different rows with one member_key and one event date. The row that keeps the member off the lists
	 * wins, so a tie can never drop an opt-out. If the rows agree on that, the higher hash wins.
	 * Arrival order never decides.
	 */
	private static boolean winsTie(SourceMember incoming, String incomingHash, Stored old) {
		if (incoming.allowsContact() != old.allowsContact()) {
			return !incoming.allowsContact();
		}
		return incomingHash.compareTo(old.rowHash()) > 0;
	}

	/** Returns read, inserted, updated, unchanged, stale, rejected. */
	private int[] loadClaims(String tenantId, long runId, String sha, Map<String, Object> root) {
		ExportParser.ClaimFeed feed = ExportParser.parseClaims(root);
		Map<String, Claim> stored = new HashMap<>();
		this.jdbc.query("select member_key, code, service_date, received_date, note from claim where tenant_id = ?",
				(RowCallbackHandler) rs -> {
					Claim claim = new Claim(rs.getString(1), rs.getString(2), rs.getObject(3, LocalDate.class),
							rs.getObject(4, LocalDate.class), rs.getString(5));
					stored.put(claim.key(), claim);
				}, tenantId);
		int inserted = 0;
		int updated = 0;
		int unchanged = 0;
		int stale = 0;
		for (Claim claim : feed.rows()) {
			Claim old = stored.get(claim.key());
			if (old == null) {
				inserted++;
			}
			else {
				int order = Claim.VERSION_ORDER.compare(claim, old);
				if (order == 0) {
					unchanged++;
					continue;
				}
				if (order < 0) {
					// An older version of a claim never overwrites a newer one.
					stale++;
					continue;
				}
				updated++;
			}
			this.jdbc.update(UPSERT_CLAIM, tenantId, claim.memberKey(), claim.code(), claim.serviceDate(),
					claim.receivedDate(), claim.note(), runId);
			stored.put(claim.key(), claim);
		}
		reject(tenantId, runId, sha, feed.rejected());
		return new int[] { feed.rowsRead(), inserted, updated, unchanged, stale, feed.rejected().size() };
	}

	private void reject(String tenantId, long runId, String sha, List<ExportParser.Rejected> rejected) {
		for (ExportParser.Rejected row : rejected) {
			this.jdbc.update(INSERT_REJECTED, runId, tenantId, row.rowNumber(), row.memberKey(), row.reason(),
					tenantId, sha, row.rowNumber());
			log.warn("row rejected tenant={} run={} row={} member_key={} reason={}", tenantId, runId, row.rowNumber(),
					row.memberKey(), row.reason());
		}
	}

	/** Recomputes the tenant's golden records. Returns created, updated, removed. */
	private int[] rebuildGolden(String tenantId) {
		List<SourceMember> rows = this.jdbc.query("""
				select member_key, event_date, first_name, last_name, sex, birth_year, preferred_language, phone,
				    care_manager, risk_tier, open_gaps, last_contact_at, last_contact_outcome, opt_out_raw,
				    enrollment_status
				from source_member where tenant_id = ?
				""", (rs, i) -> {
			OffsetDateTime contact = rs.getObject(12, OffsetDateTime.class);
			return new SourceMember(rs.getString(1), rs.getObject(2, LocalDate.class), rs.getString(3),
					rs.getString(4), rs.getString(5), (Integer) rs.getObject(6), rs.getString(7), rs.getString(8),
					rs.getString(9), (Integer) rs.getObject(10), split(rs.getString(11)),
					(contact != null) ? contact.toInstant() : null, rs.getString(13), rs.getString(14),
					rs.getString(15));
		}, tenantId);
		List<Claim> claims = this.jdbc.query(
				"select member_key, code, service_date, received_date, note from claim where tenant_id = ?",
				(rs, i) -> new Claim(rs.getString(1), rs.getString(2), rs.getObject(3, LocalDate.class),
						rs.getObject(4, LocalDate.class), rs.getString(5)),
				tenantId);
		List<GoldenMember> golden = MergeRules.merge(rows, claims);

		Map<String, String> stored = new HashMap<>();
		this.jdbc.query("select golden_id, row_hash from golden_member where tenant_id = ?",
				(RowCallbackHandler) rs -> stored.put(rs.getString(1), rs.getString(2)), tenantId);
		int created = 0;
		int updated = 0;
		for (GoldenMember member : golden) {
			String hash = member.rowHash();
			String oldHash = stored.remove(member.goldenId());
			if (hash.equals(oldHash)) {
				continue;
			}
			if (oldHash == null) {
				created++;
			}
			else {
				updated++;
			}
			this.jdbc.update(UPSERT_GOLDEN, tenantId, member.goldenId(), hash, member.matchKey(),
					String.join(",", member.sourceKeys()), member.firstName(), member.lastName(), member.sex(),
					member.birthYear(), member.preferredLanguage(), member.phone(), member.careManager(),
					member.careManagerConflict(), String.join("|", member.careManagerCandidates()), member.riskTier(),
					String.join(",", member.openGaps()), member.openGapCount(), time(member.lastContactAt()),
					member.lastContactOutcome(), member.needsPhoneUpdate(), member.optedOut(), member.optOutReason(),
					member.enrollmentStatus(), member.onOutreachList(), member.offListReason());
		}
		int removed = 0;
		for (String goldenId : stored.keySet()) {
			removed += this.jdbc.update("delete from golden_member where tenant_id = ? and golden_id = ?", tenantId,
					goldenId);
		}
		if (created + updated + removed > 0) {
			this.jdbc.update("delete from member_link where tenant_id = ?", tenantId);
			List<Object[]> links = new ArrayList<>();
			for (GoldenMember member : golden) {
				for (String key : member.sourceKeys()) {
					links.add(new Object[] { tenantId, key, member.goldenId() });
				}
			}
			this.jdbc.batchUpdate("insert into member_link (tenant_id, member_key, golden_id) values (?, ?, ?)", links);
		}
		return new int[] { created, updated, removed };
	}

	private static OffsetDateTime time(Instant instant) {
		return (instant == null) ? null : OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
	}

	private static List<String> split(String joined) {
		return (joined == null || joined.isEmpty()) ? List.of() : List.of(joined.split(","));
	}

}
