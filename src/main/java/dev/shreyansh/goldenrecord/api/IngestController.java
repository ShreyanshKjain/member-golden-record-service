package dev.shreyansh.goldenrecord.api;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import dev.shreyansh.goldenrecord.ingest.BundledExports;
import dev.shreyansh.goldenrecord.ingest.IngestService;

/** Replays the bundled export files. A replay must change nothing, and the answer shows the counts. */
@RestController
@RequestMapping("/v1/ingest")
public class IngestController {

	private final BundledExports bundledExports;

	private final AtomicBoolean replaying = new AtomicBoolean();

	public IngestController(BundledExports bundledExports) {
		this.bundledExports = bundledExports;
	}

	@PostMapping("/replay")
	public Map<String, Object> replay(@AuthenticationPrincipal Jwt jwt) {
		String tenantId = Tenant.of(jwt);
		if (!tenantId.equals(this.bundledExports.tenantId())) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This tenant has no bundled export files");
		}
		// One replay at a time. A second caller is told so at once, and holds no database connection while it waits.
		if (!this.replaying.compareAndSet(false, true)) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "A replay is already running");
		}
		try {
			List<Map<String, Object>> runs = this.bundledExports.ingestAll()
				.stream()
				.map(IngestController::json)
				.toList();
			Map<String, Object> json = new LinkedHashMap<>();
			json.put("tenant_id", tenantId);
			json.put("runs", runs);
			return json;
		}
		finally {
			this.replaying.set(false);
		}
	}

	private static Map<String, Object> json(IngestService.RunSummary run) {
		Map<String, Object> json = new LinkedHashMap<>();
		json.put("run_id", run.runId());
		json.put("source_file", run.sourceFile());
		json.put("record_type", run.recordType());
		json.put("status", run.status());
		json.put("rows_read", run.rowsRead());
		json.put("rows_inserted", run.rowsInserted());
		json.put("rows_updated", run.rowsUpdated());
		json.put("rows_unchanged", run.rowsUnchanged());
		json.put("rows_stale", run.rowsStale());
		json.put("rows_rejected", run.rowsRejected());
		json.put("golden_created", run.goldenCreated());
		json.put("golden_updated", run.goldenUpdated());
		json.put("golden_removed", run.goldenRemoved());
		return json;
	}

}
