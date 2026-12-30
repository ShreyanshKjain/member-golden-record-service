package dev.shreyansh.goldenrecord.api;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/** Short paths for the health, readiness and metrics endpoints. */
@Controller
public class AliasController {

	@GetMapping("/health")
	public String health() {
		return "forward:/actuator/health/liveness";
	}

	@GetMapping({ "/ready", "/readiness" })
	public String ready() {
		return "forward:/actuator/health/readiness";
	}

	@GetMapping("/metrics")
	public String metrics() {
		return "forward:/actuator/prometheus";
	}

}
