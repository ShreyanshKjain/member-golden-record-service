package dev.shreyansh.goldenrecord.ingest;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * Loads the export files that ship with the service. It runs at every start, so every start is also a replay.
 */
@Component
public class BundledExports implements ApplicationRunner {

	public static final List<String> FILES = List.of("members_page_1.json", "members_page_2.json",
			"members_page_3.json", "recent_claims.json");

	private final IngestService ingestService;

	private final String tenantId;

	public BundledExports(IngestService ingestService, @Value("${app.bundled-tenant}") String tenantId) {
		this.ingestService = ingestService;
		this.tenantId = tenantId;
	}

	/** The tenant that owns the bundled files. */
	public String tenantId() {
		return this.tenantId;
	}

	@Override
	public void run(ApplicationArguments args) {
		// A page that did not load could hide an opt-out, so the service does not start on partial data.
		if (ingestAll().stream().anyMatch(run -> "failed".equals(run.status()))) {
			throw new IllegalStateException("A bundled export file failed to load. The ingest_run table has the run.");
		}
	}

	public List<IngestService.RunSummary> ingestAll() {
		List<IngestService.RunSummary> runs = new ArrayList<>();
		for (String file : FILES) {
			runs.add(this.ingestService.ingest(this.tenantId, file, read(file)));
		}
		return runs;
	}

	public static String read(String file) {
		try {
			return new ClassPathResource("exports/" + file).getContentAsString(StandardCharsets.UTF_8);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

}
