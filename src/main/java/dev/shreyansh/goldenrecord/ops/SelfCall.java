package dev.shreyansh.goldenrecord.ops;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Render's free instance sleeps after 15 minutes without inbound traffic, and a sleeping instance answers HTTP 502
 * for up to two minutes. Every ten minutes the service calls its own public URL, so it stays awake.
 * Off Render the URL is not set, and the call does nothing.
 */
@Configuration
@EnableScheduling
public class SelfCall {

	private static final Logger log = LoggerFactory.getLogger(SelfCall.class);

	private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

	private final String externalUrl;

	public SelfCall(@Value("${RENDER_EXTERNAL_URL:}") String externalUrl) {
		this.externalUrl = externalUrl;
	}

	@Scheduled(initialDelayString = "PT1M", fixedDelayString = "PT10M")
	void callOwnUrl() {
		if (this.externalUrl.isBlank()) {
			return;
		}
		long start = System.nanoTime();
		try {
			HttpRequest request = HttpRequest.newBuilder(URI.create(this.externalUrl + "/actuator/health/liveness"))
				.timeout(Duration.ofSeconds(20))
				.GET()
				.build();
			int status = this.http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
			log.info("self-call status={} ms={}", status, (System.nanoTime() - start) / 1_000_000);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
		}
		catch (Exception ex) {
			log.warn("self-call failed error={}", ex.getClass().getSimpleName());
		}
	}

}
