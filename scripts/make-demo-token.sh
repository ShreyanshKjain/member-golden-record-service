#!/usr/bin/env bash
# Signs a demo JWT with an RSA private key.
# Usage: scripts/make-demo-token.sh <private-key.pem> <tenant> [days]
# The service trusts the matching public key in src/main/resources/demo-jwt-public.pem.
set -euo pipefail
key="$1"
tenant="$2"
days="${3:-30}"
b64url() { openssl base64 -A | tr '+/' '-_' | tr -d '='; }
now=$(date +%s)
exp=$((now + days * 86400))
header=$(printf '%s' '{"alg":"RS256","typ":"JWT"}' | b64url)
payload=$(printf '{"iss":"demo-issuer","aud":"member-golden-record-service","sub":"demo-client-%s","tenant":"%s","iat":%d,"exp":%d}' "$tenant" "$tenant" "$now" "$exp" | b64url)
signature=$(printf '%s.%s' "$header" "$payload" | openssl dgst -sha256 -sign "$key" -binary | b64url)
printf '%s.%s.%s\n' "$header" "$payload" "$signature"
