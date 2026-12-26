package de.tum.cit.aet.hephaestus.accounts.auth.oauth;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.util.JSONObjectUtils;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import mockwebserver3.Dispatcher;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import org.jspecify.annotations.Nullable;

/** A test OpenID provider: discovery, key set and token endpoint for any realm, over real HTTP on loopback. */
final class TestIssuer {
    static final String CLIENT_ID = "hephaestus";
    static final String CLIENT_SECRET = "test-client-secret";

    final MockWebServer server = new MockWebServer();
    final RSAKey key = rsa("issuer-key");
    final RSAKey stranger = rsa("stranger-key");
    final Map<String, String[]> codes = new ConcurrentHashMap<>();
    final Set<String> tokenRequests = ConcurrentHashMap.newKeySet();
    final Set<String> liars = ConcurrentHashMap.newKeySet();

    static TestIssuer start() {
        var issuer = new TestIssuer();
        issuer.server.setDispatcher(new Dispatcher() {
            @Override
            public MockResponse dispatch(RecordedRequest request) {
                return issuer.answer(request);
            }
        });
        try {
            issuer.server.start(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return issuer;
    }

    String origin() {
        return "http://127.0.0.1:" + server.getPort();
    }

    String issuer(String realm) {
        return origin() + "/realms/" + realm;
    }

    String code(@Nullable String challenge, String idToken) {
        String code = UUID.randomUUID().toString();
        codes.put(code, new String[] {Objects.requireNonNull(challenge), idToken});
        return code;
    }

    String sign(JWTClaimsSet claims, boolean forged) {
        RSAKey signer = forged ? stranger : key;
        var jwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256)
                        .keyID(key.getKeyID())
                        .type(JOSEObjectType.JWT)
                        .build(),
                claims);
        try {
            jwt.sign(new RSASSASigner(signer));
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
        return jwt.serialize();
    }

    private MockResponse answer(RecordedRequest request) {
        String path = request.getUrl().encodedPath();
        String[] parts = path.split("/", -1);
        if (parts.length < 3 || !"realms".equals(parts[1])) return json(404, Map.of());
        String realm = parts[2];
        String base = issuer(realm);
        if (path.endsWith("/.well-known/openid-configuration")) {
            return json(
                    200,
                    Map.of(
                            "issuer", liars.contains(realm) ? issuer("someone-else") : base,
                            "authorization_endpoint", base + "/protocol/openid-connect/auth",
                            "token_endpoint", base + "/protocol/openid-connect/token",
                            "jwks_uri", base + "/protocol/openid-connect/certs",
                            "response_types_supported", List.of("code")));
        }
        if (path.endsWith("/protocol/openid-connect/certs")) {
            return json(200, new JWKSet(key.toPublicJWK()).toJSONObject());
        }
        if (path.endsWith("/protocol/openid-connect/token") && "POST".equals(request.getMethod())) {
            tokenRequests.add(realm);
            return token(request);
        }
        return json(404, Map.of());
    }

    private MockResponse token(RecordedRequest request) {
        String expected = "Basic "
                + Base64.getEncoder()
                        .encodeToString((CLIENT_ID + ":" + CLIENT_SECRET).getBytes(StandardCharsets.UTF_8));
        if (!expected.equals(request.getHeaders().get("Authorization")))
            return json(401, Map.of("error", "invalid_client"));
        var body = request.getBody();
        Map<String, String> form = new HashMap<>();
        for (String pair : (body == null ? "" : body.utf8()).split("&", -1)) {
            int separator = pair.indexOf('=');
            if (separator > 0)
                form.put(
                        URLDecoder.decode(pair.substring(0, separator), StandardCharsets.UTF_8),
                        URLDecoder.decode(pair.substring(separator + 1), StandardCharsets.UTF_8));
        }
        String[] pending = codes.remove(form.getOrDefault("code", ""));
        // RFC 7636 § 4.6: the verifier's S256 must be the challenge that the authorization request carried.
        if (pending == null || !pending[0].equals(s256(form.getOrDefault("code_verifier", "")))) {
            return json(400, Map.of("error", "invalid_grant"));
        }
        return json(
                200,
                Map.of(
                        "access_token", "opaque-access-token",
                        "token_type", "Bearer",
                        "expires_in", 300,
                        "scope", "openid profile email",
                        "id_token", pending[1]));
    }

    private static String s256(String verifier) {
        try {
            return Base64.getUrlEncoder()
                    .withoutPadding()
                    .encodeToString(
                            MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static MockResponse json(int status, Map<String, ?> body) {
        return new MockResponse.Builder()
                .code(status)
                .addHeader("Content-Type", "application/json")
                .body(JSONObjectUtils.toJSONString(Map.copyOf(body)))
                .build();
    }

    private static RSAKey rsa(String id) {
        try {
            return new RSAKeyGenerator(2048).keyID(id).generate();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }
}
