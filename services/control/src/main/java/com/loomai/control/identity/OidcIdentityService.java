package com.loomai.control.identity;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigInteger;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.RSAPublicKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Iterator;
import java.util.Optional;
import java.util.UUID;

/**
 * OIDC resource-server token validation using JDK crypto and JWKS.
 * Supported JWS algorithms: RS256, RS384, RS512 (the common OIDC default).
 * Token claims are validated for signature, exp/nbf, issuer, audience and UUID claims.
 * No Spring Security web filter chain is installed; the existing identity filter
 * and AccessInterceptor remain the single request identity/authorization path.
 */
@Service
public class OidcIdentityService {
    private static final Logger log = LoggerFactory.getLogger(OidcIdentityService.class);
    public record Identity(UUID tenantId, UUID userId) {}
    private record Cache(String json, long loadedAt) {}

    private final ObjectMapper json;
    private final String jwkSetUri, issuer, audience, tenantClaim, userClaim;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final long cacheMillis;
    private volatile Cache cache;

    public OidcIdentityService(ObjectMapper json,
                               @Value("${loom.identity.oidc.jwk-set-uri:}") String jwkSetUri,
                               @Value("${loom.identity.oidc.issuer:}") String issuer,
                               @Value("${loom.identity.oidc.audience:}") String audience,
                               @Value("${loom.identity.oidc.tenant-claim:tenant_id}") String tenantClaim,
                               @Value("${loom.identity.oidc.user-claim:sub}") String userClaim,
                               @Value("${loom.identity.oidc.cache-seconds:300}") long cacheSeconds) {
        this.json = json; this.jwkSetUri = jwkSetUri; this.issuer = issuer; this.audience = audience;
        this.tenantClaim = tenantClaim; this.userClaim = userClaim;
        this.cacheMillis = Math.max(5, Math.min(cacheSeconds, 3600)) * 1000;
    }

    public boolean enabled() { return !jwkSetUri.isBlank(); }
    public boolean looksLikeJwt(String token) { return token != null && token.chars().filter(c -> c == '.').count() == 2; }

    public Optional<Identity> resolve(String token) {
        if (!enabled() || token == null) return Optional.empty();
        try {
            String[] parts = token.split("\\.", -1);
            if (parts.length != 3) return Optional.empty();
            JsonNode header = json.readTree(Base64.getUrlDecoder().decode(parts[0]));
            JsonNode claims = json.readTree(Base64.getUrlDecoder().decode(parts[1]));
            String alg = header.path("alg").asText("");
            String digest = switch (alg) {
                case "RS256" -> "SHA256withRSA";
                case "RS384" -> "SHA384withRSA";
                case "RS512" -> "SHA512withRSA";
                default -> null;
            };
            if (digest == null) return Optional.empty();
            JsonNode key = findKey(header.path("kid").asText(""));
            if (key == null) return Optional.empty();
            PublicKey publicKey = rsaKey(key);
            Signature verifier = Signature.getInstance(digest);
            verifier.initVerify(publicKey);
            verifier.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
            if (!verifier.verify(Base64.getUrlDecoder().decode(parts[2]))) return Optional.empty();
            validateClaims(claims);
            String tenant = claims.path(tenantClaim).asText("");
            String user = claims.path(userClaim).asText("");
            if (tenant.isBlank() || user.isBlank()) return Optional.empty();
            return Optional.of(new Identity(UUID.fromString(tenant), UUID.fromString(user)));
        } catch (Exception e) {
            log.debug("OIDC JWT rejected: {}", e.getMessage());
            return Optional.empty();
        }
    }

    private void validateClaims(JsonNode claims) {
        long now = Instant.now().getEpochSecond();
        if (claims.path("exp").asLong(Long.MIN_VALUE) <= now) throw new IllegalArgumentException("JWT expired");
        if (claims.has("nbf") && claims.path("nbf").asLong() > now) throw new IllegalArgumentException("JWT not yet valid");
        if (!issuer.isBlank() && !issuer.equals(claims.path("iss").asText())) throw new IllegalArgumentException("JWT issuer mismatch");
        if (!audience.isBlank()) {
            JsonNode aud = claims.get("aud");
            boolean matches = aud != null && (aud.isTextual() ? audience.equals(aud.asText()) : aud.isArray() && contains(aud, audience));
            if (!matches) throw new IllegalArgumentException("JWT audience mismatch");
        }
    }
    private boolean contains(JsonNode array, String expected) {
        for (JsonNode n : array) if (expected.equals(n.asText())) return true;
        return false;
    }

    private JsonNode findKey(String kid) throws Exception {
        JsonNode keys = jwks().path("keys");
        if (!keys.isArray()) return null;
        for (JsonNode k : keys) {
            if ("RSA".equals(k.path("kty").asText()) && (kid.isBlank() || kid.equals(k.path("kid").asText()))) return k;
        }
        return null;
    }
    private JsonNode jwks() throws Exception {
        long now = System.currentTimeMillis();
        Cache c = cache;
        if (c != null && now - c.loadedAt < cacheMillis) return json.readTree(c.json());
        HttpRequest request = HttpRequest.newBuilder(URI.create(jwkSetUri)).timeout(Duration.ofSeconds(5)).GET().build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() < 200 || response.statusCode() >= 300) throw new IllegalStateException("JWKS HTTP " + response.statusCode());
        JsonNode parsed = json.readTree(response.body());
        if (!parsed.path("keys").isArray()) throw new IllegalStateException("JWKS keys missing");
        cache = new Cache(response.body(), now);
        return parsed;
    }
    private PublicKey rsaKey(JsonNode k) throws Exception {
        BigInteger n = new BigInteger(1, Base64.getUrlDecoder().decode(k.path("n").asText()));
        BigInteger e = new BigInteger(1, Base64.getUrlDecoder().decode(k.path("e").asText()));
        return KeyFactory.getInstance("RSA").generatePublic(new RSAPublicKeySpec(n, e));
    }
}
