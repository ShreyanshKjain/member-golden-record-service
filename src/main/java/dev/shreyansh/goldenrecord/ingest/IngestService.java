package dev.shreyansh.goldenrecord.ingest;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import dev.shreyansh.goldenrecord.domain.Claim;
import dev.shreyansh.goldenrecord.domain.GoldenMember;
import dev.shreyansh.goldenrecord.domain.MergeRules;
import dev.shreyansh.goldenrecord.domain.SourceMember;
import dev.shreyansh.goldenrecord.store.GoldenStore;
import io.micrometer.core.instrument.MeterRegistry;

/**
 * Loads one export file for one tenant, then rebuilds that tenant's golden records.
 * A replay of the same file changes nothing: a source row is keyed by tenant and member_key,
 * the newest event date wins, and a golden record is rewritten only when its content changed.
 * The rules are here. The SQL is in GoldenStore.
 */
@Service
public class IngestService {

	private static final Logger log = LoggerFactory.getLogger(IngestService.class);

	/** What one ingest run did. */
	public record RunSummary(long runId, String tenantId, String sourceFile, String recordType, String status,
			int rowsRead, int rowsInserted, int rowsUpdated, int rowsUnchanged, int rowsStale, int rowsRejected,
			int goldenCreated, int goldenUpdated, int goldenRemoved) {
	}

	private final GoldenStore store;

	private final TransactionTemplate transaction;

	private final MeterRegistry meters;

	private final AtomicLong lastSuccessEpochSeconds = new AtomicLong();

	public IngestService(GoldenStore store, PlatformTransactionManager transactionManager, MeterRegistry meters) {
		this.store = store;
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
			long runId = this.store.startRun(tenantId, sourceFile, "unknown", sha);
			return fail(runId, tenantId, sourceFile, "unknown", ex);
		}
		boolean members = ExportParser.isMemberPage(root);
		String recordType = members ? "members" : "claims";
		long runId = this.store.startRun(tenantId, sourceFile, recordType, sha);
		try {
			RunSummary summary = this.transaction.execute(status -> {
				// One ingest at a time per tenant.
				this.store.lockTenant(tenantId);
				int[] counts = members ? loadMembers(tenantId, runId, sha, root)
						: loadClaims(tenantId, runId, sha, root);
				int[] golden = rebuildGolden(tenantId);
				this.store.finishRun(runId, counts, golden);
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

	private RunSummary fail(long runId, String tenantId, String sourceFile, String recordType, RuntimeException ex) {
		this.store.failRun(runId);
		this.meters.counter("golden.ingest.failed.runs").increment();
		// The error text can quote the file, so only the error type is logged.
		log.warn("ingest failed tenant={} file={} run={} error={}", tenantId, sourceFile, runId,
				ex.getClass().getSimpleName());
		return new RunSummary(runId, tenantId, sourceFile, recordType, "failed", 0, 0, 0, 0, 0, 0, 0, 0, 0);
	}

	/** Returns read, inserted, updated, unchanged, stale, rejected. */
	private int[] loadMembers(String tenantId, long runId, String sha, Map<String, Object> root) {
		ExportParser.MemberPage page = ExportParser.parseMembers(root);
		this.store.setRunEventDate(runId, page.snapshotDate());
		Map<String, GoldenStore.StoredMember> stored = this.store.storedMembers(tenantId);
		int inserted = 0;
		int updated = 0;
		int unchanged = 0;
		int stale = 0;
		for (SourceMember row : page.rows()) {
			String hash = row.rowHash();
			GoldenStore.StoredMember old = stored.get(row.memberKey());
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
			this.store.upsertSourceMember(tenantId, row, hash, runId);
			stored.put(row.memberKey(), new GoldenStore.StoredMember(row.eventDate(), hash, row.allowsContact()));
		}
		reject(tenantId, runId, sha, page.rejected());
		return new int[] { page.rowsRead(), inserted, updated, unchanged, stale, page.rejected().size() };
	}

	/**
	 * Two different rows with one member_key and one event date. The row that keeps the member off the lists
	 * wins, so a tie can never drop an opt-out. If the rows agree on that, the higher hash wins.
	 * Arrival order never decides.
	 */
	private static boolean winsTie(SourceMember incoming, String incomingHash, GoldenStore.StoredMember old) {
		if (incoming.allowsContact() != old.allowsContact()) {
			return !incoming.allowsContact();
		}
		return incomingHash.compareTo(old.rowHash()) > 0;
	}

	/** Returns read, inserted, updated, unchanged, stale, rejected. */
	private int[] loadClaims(String tenantId, long runId, String sha, Map<String, Object> root) {
		ExportParser.ClaimFeed feed = ExportParser.parseClaims(root);
		Map<String, Claim> stored = new HashMap<>();
		for (Claim claim : this.store.claims(tenantId)) {
			stored.put(claim.key(), claim);
		}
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
			this.store.upsertClaim(tenantId, claim, runId);
			stored.put(claim.key(), claim);
		}
		reject(tenantId, runId, sha, feed.rejected());
		return new int[] { feed.rowsRead(), inserted, updated, unchanged, stale, feed.rejected().size() };
	}

	private void reject(String tenantId, long runId, String sha, List<ExportParser.Rejected> rejected) {
		for (ExportParser.Rejected row : rejected) {
			this.store.insertRejected(runId, tenantId, sha, row.rowNumber(), row.memberKey(), row.reason());
			log.warn("row rejected tenant={} run={} row={} reason={}", tenantId, runId, row.rowNumber(), row.reason());
		}
	}

	/** Recomputes the tenant's golden records. Returns created, updated, removed. */
	private int[] rebuildGolden(String tenantId) {
		List<GoldenMember> golden = MergeRules.merge(this.store.sourceMembers(tenantId), this.store.claims(tenantId));
		Map<String, String> stored = this.store.goldenHashes(tenantId);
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
			this.store.upsertGolden(tenantId, member, hash);
		}
		int removed = 0;
		for (String goldenId : stored.keySet()) {
			removed += this.store.deleteGolden(tenantId, goldenId);
		}
		if (created + updated + removed > 0) {
			this.store.replaceLinks(tenantId, golden);
		}
		return new int[] { created, updated, removed };
	}

}
