package dev.shreyansh.goldenrecord;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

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
		assertThat(snapshot.get("listed")).isEqualTo(77L);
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
	}

	@Test
	void aBrokenFileFailsItsRunAndChangesNothing() {
		Map<String, Object> before = snapshot();
		IngestService.RunSummary run = this.ingestService.ingest(TENANT, "broken.json", "{ this is not json");
		assertThat(run.status()).isEqualTo("failed");
		assertThat(snapshot()).isEqualTo(before);
	}

}
