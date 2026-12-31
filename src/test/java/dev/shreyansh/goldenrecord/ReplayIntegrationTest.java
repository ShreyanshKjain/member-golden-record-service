package dev.shreyansh.goldenrecord;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import dev.shreyansh.goldenrecord.domain.GoldenMember;
import dev.shreyansh.goldenrecord.ingest.BundledExports;
import dev.shreyansh.goldenrecord.ingest.IngestService;
import dev.shreyansh.goldenrecord.store.GoldenStore;

/**
 * Runs the whole service against a real PostgreSQL. It needs a database, so it runs only when
 * SPRING_DATASOURCE_PASSWORD is set, as it is in the test workflow.
 */
@SpringBootTest
@EnabledIfEnvironmentVariable(named = "SPRING_DATASOURCE_PASSWORD", matches = ".+")
class ReplayIntegrationTest {

	private static final String TENANT = "oak-meridian";

	@Autowired
	private BundledExports bundledExports;

	@Autowired
	private IngestService ingestService;

	@Autowired
	private GoldenStore store;

	@Autowired
	private JdbcTemplate jdbc;

	/** The counts of the tenant plus one hash over every golden record. */
	private Map<String, Object> snapshot() {
		return this.jdbc.queryForMap("""
				select (select count(*) from source_member where tenant_id = ?) as source_rows,
				    (select count(*) from claim where tenant_id = ?) as claims,
				    (select count(*) from golden_member where tenant_id = ?) as golden,
				    (select count(*) from golden_member where tenant_id = ? and on_outreach_list) as listed,
				    (select md5(string_agg(golden_id || row_hash, ',' order by golden_id))
				        from golden_member where tenant_id = ?) as golden_hash,
				    (select md5(string_agg(member_key || event_date::text || row_hash, ',' order by member_key))
				        from source_member where tenant_id = ?) as source_hash
				""", TENANT, TENANT, TENANT, TENANT, TENANT, TENANT);
	}

	@Test
	void theStoredCountsMatchTheFiles() {
		Map<String, Object> snapshot = snapshot();
		assertThat(snapshot.get("source_rows")).isEqualTo(115L);
		assertThat(snapshot.get("claims")).isEqualTo(8L);
		assertThat(snapshot.get("golden")).isEqualTo(112L);
		assertThat(snapshot.get("listed")).isEqualTo(78L);
		assertThat(this.store.latestSnapshotDate(TENANT)).contains(java.time.LocalDate.parse("2026-12-14"));
	}

	@Test
	void aReplayOfEveryFileChangesNothing() {
		Map<String, Object> before = snapshot();
		List<IngestService.RunSummary> runs = this.bundledExports.ingestAll();
		assertThat(runs).hasSize(4).allSatisfy(run -> {
			assertThat(run.status()).isEqualTo("succeeded");
			assertThat(run.rowsInserted()).isZero();
			assertThat(run.rowsUpdated()).isZero();
			assertThat(run.rowsUnchanged()).isEqualTo(run.rowsRead());
			assertThat(run.goldenCreated() + run.goldenUpdated() + run.goldenRemoved()).isZero();
		});
		assertThat(snapshot()).isEqualTo(before);
	}

	@Test
	void anOlderExportNeverOverwritesANewerOne() {
		Map<String, Object> before = snapshot();
		String current = BundledExports.read("members_page_3.json");
		String older = current.replaceFirst("\"snapshot_date\"\\s*:\\s*\"2026-12-14\"", "\"snapshot_date\": \"2026-11-01\"")
			.replace("\"active\"", "\"deceased\"");
		assertThat(older).isNotEqualTo(current).contains("2026-11-01");
		IngestService.RunSummary run = this.ingestService.ingest(TENANT, "older_members_page_3.json", older);
		assertThat(run.status()).isEqualTo("succeeded");
		assertThat(run.rowsStale()).isEqualTo(run.rowsRead()).isEqualTo(15);
		assertThat(run.rowsUpdated()).isZero();
		assertThat(snapshot()).isEqualTo(before);
	}

	@Test
	void anotherTenantSeesNoMember() {
		assertThat(this.store.findByAnyKey(TENANT, "SYN-M-455594")).isPresent();
		assertThat(this.store.findByAnyKey("pine-valley", "SYN-M-455594")).isEmpty();
		assertThat(this.store.findByCareManager("pine-valley", "Alvarez R.")).isEmpty();
		assertThat(this.store.careManagers("pine-valley")).isEmpty();
		assertThat(this.store.latestSnapshotDate("pine-valley")).isEmpty();
	}

	@Test
	void aBrokenFileFailsItsRunAndChangesNothing() {
		Map<String, Object> before = snapshot();
		IngestService.RunSummary run = this.ingestService.ingest(TENANT, "broken.json", "{ this is not json");
		assertThat(run.status()).isEqualTo("failed");
		assertThat(snapshot()).isEqualTo(before);
	}

	/** A tenant of its own for a test that writes its own rows, so the Oak Meridian counts stay exact. */
	private static String freshTenant() {
		return "test-" + UUID.randomUUID().toString().substring(0, 8);
	}

	private static String memberPage(String... rows) {
		return "{\"snapshot_date\": \"2026-12-14\", \"data\": [" + String.join(",", rows) + "]}";
	}

	private static String member(String key, String optOut) {
		return """
				{"member_key": "%s", "first_name": "Ann", "last_name": "Stone", "birth_year": 1950,
				 "phone": "(816) 555-0101", "care_manager": "Gomez L.", "open_gaps": ["CBP"],
				 "outreach_opt_out": "%s", "enrollment_status": "active"}
				""".formatted(key, optOut);
	}

	private static String claimFeed(String receivedDate, String note) {
		return """
				{"data": [{"member_key": "T-1", "code": "CBP", "service_date": "2026-12-15",
				 "received_date": "%s", "note": "%s"}]}
				""".formatted(receivedDate, note);
	}

	@Test
	void aTieOnTheEventDateNeverDropsAnOptOut() {
		String optedOut = memberPage(member("T-1", "Y"));
		String contactable = memberPage(member("T-1", "N"));
		for (boolean optOutArrivesFirst : new boolean[] { true, false }) {
			String tenant = freshTenant();
			this.ingestService.ingest(tenant, "first.json", optOutArrivesFirst ? optedOut : contactable);
			this.ingestService.ingest(tenant, "second.json", optOutArrivesFirst ? contactable : optedOut);
			GoldenMember golden = this.store.findByAnyKey(tenant, "T-1").orElseThrow();
			assertThat(golden.optedOut()).as("opt-out arrives first: %s", optOutArrivesFirst).isTrue();
			assertThat(golden.onOutreachList()).isFalse();
		}
	}

	@Test
	void aReplayAddsNoSecondDeadLetter() {
		String tenant = freshTenant();
		String file = memberPage(member("T-1", "N"), "{\"member_key\": \"T-2\", \"birth_year\": \"not a year\"}");
		IngestService.RunSummary first = this.ingestService.ingest(tenant, "one_bad_row.json", file);
		IngestService.RunSummary replay = this.ingestService.ingest(tenant, "one_bad_row.json", file);
		assertThat(first.status()).isEqualTo("succeeded");
		assertThat(first.rowsInserted()).isEqualTo(1);
		assertThat(first.rowsRejected()).isEqualTo(1);
		assertThat(replay.rowsUnchanged()).isEqualTo(1);
		assertThat(replay.rowsRejected()).isEqualTo(1);
		assertThat(this.jdbc.queryForObject("select count(*) from rejected_record where tenant_id = ?", Long.class,
				tenant))
			.isEqualTo(1L);
	}

	@Test
	void anOlderVersionOfAClaimNeverOverwritesANewerOne() {
		String tenant = freshTenant();
		this.ingestService.ingest(tenant, "members.json", memberPage(member("T-1", "N")));
		this.ingestService.ingest(tenant, "claims_newer.json", claimFeed("2026-12-19", "closes_gap"));
		assertThat(this.store.findByAnyKey(tenant, "T-1").orElseThrow().openGaps()).isEmpty();
		IngestService.RunSummary older = this.ingestService.ingest(tenant, "claims_older.json",
				claimFeed("2026-12-17", "informational"));
		assertThat(older.rowsStale()).isEqualTo(1);
		assertThat(older.goldenUpdated()).isZero();
		assertThat(this.store.findByAnyKey(tenant, "T-1").orElseThrow().openGaps()).isEmpty();
	}

	@Test
	void aNewerExportReplacesAnOlderOneAndTouchesNoOtherTenant() {
		Map<String, Object> oakMeridian = snapshot();
		String tenant = freshTenant();
		this.ingestService.ingest(tenant, "members.json", memberPage(member("T-1", "N")));
		assertThat(this.store.findByAnyKey(tenant, "T-1").orElseThrow().onOutreachList()).isTrue();
		String newer = memberPage(member("T-1", "Y")).replace("2026-12-14", "2026-12-20");
		IngestService.RunSummary run = this.ingestService.ingest(tenant, "members_newer.json", newer);
		assertThat(run.rowsUpdated()).isEqualTo(1);
		assertThat(this.store.findByAnyKey(tenant, "T-1").orElseThrow().onOutreachList()).isFalse();
		assertThat(this.store.findByAnyKey(tenant, "SYN-M-455594")).isEmpty();
		assertThat(snapshot()).isEqualTo(oakMeridian);
	}

	@Test
	void aMemberWithTwoCareManagersIsFoundUnderEachOfThem() {
		for (String manager : new String[] { "Alvarez R.", "Jackson D." }) {
			assertThat(this.store.findByCareManager(TENANT, manager)).extracting(GoldenMember::goldenId)
				.contains("SYN-M-182186");
			assertThat(this.store.careManagers(TENANT))
				.anySatisfy(row -> assertThat(row.get("care_manager")).isEqualTo(manager));
		}
		assertThat(this.store.findByCareManager(TENANT, "Gomez L.")).extracting(GoldenMember::goldenId)
			.doesNotContain("SYN-M-182186");
		assertThat(this.store.findByAnyKey(TENANT, "SYN-M-815779").orElseThrow().onOutreachList()).isTrue();
	}

}
