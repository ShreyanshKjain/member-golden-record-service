package dev.shreyansh.goldenrecord.api;

import java.util.regex.Pattern;

import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.server.ResponseStatusException;

/**
 * The tenant of a call. It comes from the verified token only, never from the URL, a header or the body.
 * Every /v1 call goes through here, so a token with no expiry reaches no tenant.
 */
public final class Tenant {

	private static final Pattern VALID = Pattern.compile("[a-z0-9][a-z0-9-]{0,39}");

	private Tenant() {
	}

	public static String of(Jwt jwt) {
		if (jwt == null || jwt.getExpiresAt() == null) {
			// Sessions must time out. The decoder rejects an expired token, but it accepts a token with no expiry.
			throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "The token has no expiry");
		}
		String tenant = jwt.getClaimAsString("tenant");
		if (tenant == null || !VALID.matcher(tenant).matches()) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN, "The token names no tenant");
		}
		return tenant;
	}

}
