package dev.shreyansh.goldenrecord.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.server.ResponseStatusException;

class TenantTest {

	private static Jwt.Builder token() {
		return Jwt.withTokenValue("token").header("alg", "RS256").subject("demo-client");
	}

	private static Jwt.Builder expiringToken() {
		return token().expiresAt(Instant.now().plusSeconds(60));
	}

	private static void assertRefused(Jwt jwt, HttpStatus status) {
		assertThatThrownBy(() -> Tenant.of(jwt)).isInstanceOfSatisfying(ResponseStatusException.class,
				ex -> assertThat(ex.getStatusCode()).isEqualTo(status));
	}

	@Test
	void theTenantComesFromTheTokenClaim() {
		assertThat(Tenant.of(expiringToken().claim("tenant", "oak-meridian").build())).isEqualTo("oak-meridian");
	}

	@Test
	void aTokenWithNoExpiryIsRefused() {
		assertRefused(token().claim("tenant", "oak-meridian").build(), HttpStatus.UNAUTHORIZED);
		assertRefused(null, HttpStatus.UNAUTHORIZED);
	}

	@Test
	void aTokenWithNoTenantOrAMalformedTenantIsRefused() {
		assertRefused(expiringToken().build(), HttpStatus.FORBIDDEN);
		for (String tenant : new String[] { "", "Oak Meridian", "../other", "oak_meridian" }) {
			assertRefused(expiringToken().claim("tenant", tenant).build(), HttpStatus.FORBIDDEN);
		}
	}

}
