package de.tum.cit.aet.hephaestus.accounts.sessions.jwt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.github.benmanes.caffeine.cache.Caffeine;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.PlainHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWKSelector;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.sessions.auth.AuthMetrics;
import de.tum.cit.aet.hephaestus.accounts.sessions.auth.AuthProperties;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEvent;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventData;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventLogger;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventWriter;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.caffeine.CaffeineCache;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.cache.support.SimpleCacheManager;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthenticationToken;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationProvider;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

class RevocationAwareJwtDecoderTest extends BaseUnitTest {

    private static final URI ISSUER = URI.create("https://auth.example.test");
    private static final String AUDIENCE = "hephaestus-spa";
    // Anchor to real wall-clock: the NimbusJwtDecoder's default exp/nbf validators use the system
    // clock, so the token's iat/exp must straddle "now".
    private static final Instant NOW = Instant.now();

    private ECKey signingKey;
    private JWKSource<SecurityContext> jwkSource;
    private NimbusJwtEncoder encoder;
    private AuthProperties properties;
    private Clock clock;
    private SimpleMeterRegistry meterRegistry;
    private AuthMetrics metrics;
    private AuthEventWriter authEventWriter;

    @BeforeEach
    void setUp() throws Exception {
        signingKey = new ECKeyGenerator(Curve.P_256)
                .keyID(UUID.randomUUID().toString())
                .keyUse(KeyUse.SIGNATURE)
                .generate();
        JWKSet set = new JWKSet(List.of(signingKey));
        jwkSource = (JWKSelector selector, SecurityContext ctx) -> selector.select(set);
        encoder = new NimbusJwtEncoder(jwkSource);
        clock = Clock.fixed(NOW, ZoneOffset.UTC);

        properties = mock(AuthProperties.class);
        lenient().when(properties.issuer()).thenReturn(ISSUER);
        lenient().when(properties.audience()).thenReturn(AUDIENCE);

        meterRegistry = new SimpleMeterRegistry();
        metrics = new AuthMetrics(meterRegistry);
        authEventWriter = mock(AuthEventWriter.class);
    }

    /** A JwtSigningKeyService stub that exposes the test JWK source — the decoder's only key boundary. */
    private JwtSigningKeyService keyService(JWKSource<SecurityContext> source) {
        JwtSigningKeyService svc = mock(JwtSigningKeyService.class);
        lenient().when(svc.get(any(JWKSelector.class), any())).thenAnswer(inv -> source.get(inv.getArgument(0), null));
        return svc;
    }

    private RevocationAwareJwtDecoder decoder(IssuedJwtRepository repo, CacheManager cacheManager) {
        return new RevocationAwareJwtDecoder(
                keyService(jwkSource),
                new AccessTokenAdmission(repo, mock(AccountRepository.class)),
                new AuthEventLogger(authEventWriter, _ -> null),
                properties,
                cacheManager,
                clock,
                metrics);
    }

    private static CacheManager cacheManager() {
        return new ConcurrentMapCacheManager(RevocationAwareJwtDecoder.CACHE_NAME);
    }

    private String mint(UUID jti, String iss, String aud, Instant exp) {
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(iss)
                .subject("42")
                .audience(List.of(aud))
                .id(jti.toString())
                .issuedAt(exp.minus(Duration.ofMinutes(30))) // iat strictly before exp in every case
                .expiresAt(exp)
                .build();
        JwsHeader header = JwsHeader.with(SignatureAlgorithm.ES256)
                .keyId(signingKey.getKeyID())
                .build();
        return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }

    private String validToken(UUID jti) {
        return mint(jti, ISSUER.toString(), AUDIENCE, NOW.plus(Duration.ofMinutes(15)));
    }

    /** A signature/issuer/audience-valid token whose jti claim is set verbatim (or omitted when null). */
    private String mintWithRawJti(@Nullable String rawJtiOrNull) {
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                .issuer(ISSUER.toString())
                .subject("42")
                .audience(List.of(AUDIENCE))
                .issuedAt(NOW.minus(Duration.ofMinutes(1)))
                .expiresAt(NOW.plus(Duration.ofMinutes(15)));
        if (rawJtiOrNull != null) {
            claims.id(rawJtiOrNull);
        }
        JwsHeader header = JwsHeader.with(SignatureAlgorithm.ES256)
                .keyId(signingKey.getKeyID())
                .build();
        return encoder.encode(JwtEncoderParameters.from(header, claims.build())).getTokenValue();
    }

    @Test
    void shouldRejectADelegatedTokenWhenItsSignatureIsStillValid() {
        IssuedJwtRepository repo = mock(IssuedJwtRepository.class);
        var claims = JwtClaimsSet.builder()
                .issuer(ISSUER.toString())
                .subject("42")
                .audience(List.of(AUDIENCE))
                .id(UUID.randomUUID().toString())
                .issuedAt(NOW.minusSeconds(60))
                .expiresAt(NOW.plusSeconds(600))
                .claim("act", Map.of("sub", "7"))
                .build();
        var header = JwsHeader.with(SignatureAlgorithm.ES256)
                .keyId(signingKey.getKeyID())
                .build();
        String token = encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();

        assertThatThrownBy(() -> decoder(repo, cacheManager()).decode(token)).isInstanceOf(BadJwtException.class);
        verifyNoInteractions(repo);
    }

    /** An MCP client token never reaches the REST API, even where its audience is the web app's. */
    @Test
    void shouldRejectAnMcpClientTokenWhoseAudienceIsTheWebApps() {
        IssuedJwtRepository repo = mock(IssuedJwtRepository.class);
        var claims = JwtClaimsSet.builder()
                .issuer(ISSUER.toString())
                .subject("42")
                .audience(List.of(AUDIENCE))
                .id(UUID.randomUUID().toString())
                .issuedAt(NOW.minusSeconds(60))
                .expiresAt(NOW.plusSeconds(600))
                .claim("scope", "practices:read")
                .build();
        var header = JwsHeader.with(SignatureAlgorithm.ES256)
                .keyId(signingKey.getKeyID())
                .build();
        String token = encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();

        assertThatThrownBy(() -> decoder(repo, cacheManager()).decode(token)).isInstanceOf(BadJwtException.class);
        assertThatThrownBy(() -> RevocationAwareJwtDecoder.localSignatureDecoder(keyService(jwkSource), properties)
                        .decode(token))
                .isInstanceOf(BadJwtException.class);
        verifyNoInteractions(repo);
    }

    @Test
    void rejectsTokenWithMissingJti() {
        // A signature-valid token with no jti is a client error → 401 (BadJwtException), not a 500.
        IssuedJwtRepository repo = mock(IssuedJwtRepository.class);
        assertThatThrownBy(() -> decoder(repo, cacheManager()).decode(mintWithRawJti(null)))
                .isInstanceOf(BadJwtException.class)
                .hasMessageContaining("missing jti");
    }

    @Test
    void rejectsTokenWithMalformedJti() {
        IssuedJwtRepository repo = mock(IssuedJwtRepository.class);
        assertThatThrownBy(() -> decoder(repo, cacheManager()).decode(mintWithRawJti("not-a-uuid")))
                .isInstanceOf(BadJwtException.class)
                .hasMessageContaining("malformed jti");
    }

    @Test
    void shouldRefuseTheFirstHostsTokenEvenAfterACacheHit() {
        UUID jti = UUID.randomUUID();
        var repo = mock(IssuedJwtRepository.class);
        var row = new IssuedJwt(jti, 42L, NOW, NOW.plus(Duration.ofMinutes(15)));
        when(repo.findActive(eq(jti), any())).thenReturn(Optional.of(row));
        var decoder = decoder(repo, cacheManager());
        String token = validToken(jti);
        new OrganizationContext(1, ISSUER.getHost(), true)
                .bind()
                .run(() -> assertThat(decoder.decode(token).getId()).isEqualTo(jti.toString()));
        new OrganizationContext(2, "other.example.test", false)
                .bind()
                .run(() -> assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtException.class));
        verify(repo).findActive(eq(jti), any());
    }

    @Test
    void acceptsValidNonRevokedToken() {
        UUID jti = UUID.randomUUID();
        IssuedJwtRepository repo = mock(IssuedJwtRepository.class);
        IssuedJwt row = new IssuedJwt(jti, 42L, NOW, NOW.plus(Duration.ofMinutes(15)));
        when(repo.findActive(eq(jti), any())).thenReturn(Optional.of(row));

        Jwt decoded = decoder(repo, cacheManager()).decode(validToken(jti));

        assertThat(decoded.getId()).isEqualTo(jti.toString());
        assertThat(decoded.getSubject()).isEqualTo("42");
    }

    @Test
    void rejectsRevokedJti() {
        UUID jti = UUID.randomUUID();
        IssuedJwtRepository repo = mock(IssuedJwtRepository.class);
        when(repo.findActive(eq(jti), any())).thenReturn(Optional.empty()); // revoked/expired/unknown

        RevocationAwareJwtDecoder decoder = decoder(repo, cacheManager());

        // BadJwtException (not a bare JwtException): this subtype is what makes Spring's
        // JwtAuthenticationProvider answer a revoked token with 401, not 500. Asserting the exact
        // type pins that production contract (covered end-to-end by CookieAuthenticationIntegrationTest).
        assertThatThrownBy(() -> decoder.decode(validToken(jti)))
                .isInstanceOf(BadJwtException.class)
                .hasMessageContaining("revoked");
    }

    @Test
    void rejectsTamperedSignature() {
        UUID jti = UUID.randomUUID();
        IssuedJwtRepository repo = mock(IssuedJwtRepository.class);
        lenient()
                .when(repo.findActive(eq(jti), any()))
                .thenReturn(Optional.of(new IssuedJwt(jti, 42L, NOW, NOW.plus(Duration.ofMinutes(15)))));

        String token = validToken(jti);
        // Flip the FIRST character of the signature segment. (Flipping the LAST char is flaky: the
        // final base64url char only carries the signature's trailing bits, which can decode to the
        // same bytes; the first char always contributes a full, significant byte.)
        int sigStart = token.lastIndexOf('.') + 1;
        char first = token.charAt(sigStart);
        String tampered = token.substring(0, sigStart) + (first == 'A' ? 'B' : 'A') + token.substring(sigStart + 1);

        assertThatThrownBy(() -> decoder(repo, cacheManager()).decode(tampered)).isInstanceOf(JwtException.class);
    }

    @Test
    void rejectsTokenSignedByDifferentKey() throws Exception {
        // Sign with an attacker key; the decoder only trusts the real key source.
        ECKey attackerKey = new ECKeyGenerator(Curve.P_256)
                .keyID(signingKey.getKeyID())
                .keyUse(KeyUse.SIGNATURE)
                .generate();
        JWKSet attackerSet = new JWKSet(List.of(attackerKey));
        JWKSource<SecurityContext> attackerSource = (JWKSelector sel, SecurityContext ctx) -> sel.select(attackerSet);
        NimbusJwtEncoder attackerEncoder = new NimbusJwtEncoder(attackerSource);

        UUID jti = UUID.randomUUID();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(ISSUER.toString())
                .subject("42")
                .audience(List.of(AUDIENCE))
                .id(jti.toString())
                .issuedAt(NOW.minus(Duration.ofMinutes(1)))
                .expiresAt(NOW.plus(Duration.ofMinutes(15)))
                .build();
        JwsHeader header = JwsHeader.with(SignatureAlgorithm.ES256)
                .keyId(signingKey.getKeyID())
                .build();
        String forged = attackerEncoder
                .encode(JwtEncoderParameters.from(header, claims))
                .getTokenValue();

        IssuedJwtRepository repo = mock(IssuedJwtRepository.class);
        assertThatThrownBy(() -> decoder(repo, cacheManager()).decode(forged)).isInstanceOf(JwtException.class);
    }

    @Test
    void rejectsExpiredToken() {
        UUID jti = UUID.randomUUID();
        IssuedJwtRepository repo = mock(IssuedJwtRepository.class);
        String expired = mint(jti, ISSUER.toString(), AUDIENCE, NOW.minus(Duration.ofMinutes(1)));

        assertThatThrownBy(() -> decoder(repo, cacheManager()).decode(expired)).isInstanceOf(JwtException.class);
    }

    @Test
    void rejectsWrongIssuer() {
        UUID jti = UUID.randomUUID();
        IssuedJwtRepository repo = mock(IssuedJwtRepository.class);
        String wrongIss = mint(jti, "https://evil.example.test", AUDIENCE, NOW.plus(Duration.ofMinutes(15)));

        assertThatThrownBy(() -> decoder(repo, cacheManager()).decode(wrongIss)).isInstanceOf(JwtException.class);
    }

    @Test
    void rejectsWrongAudience() {
        UUID jti = UUID.randomUUID();
        IssuedJwtRepository repo = mock(IssuedJwtRepository.class);
        String wrongAud = mint(jti, ISSUER.toString(), "some-other-audience", NOW.plus(Duration.ofMinutes(15)));

        assertThatThrownBy(() -> decoder(repo, cacheManager()).decode(wrongAud)).isInstanceOf(JwtException.class);
    }

    @Test
    void failsClosedWhenRevocationStoreErrors() {
        UUID jti = UUID.randomUUID();
        IssuedJwtRepository repo = mock(IssuedJwtRepository.class);
        when(repo.findActive(eq(jti), any())).thenThrow(new RuntimeException("db down"));

        assertThatThrownBy(() -> decoder(repo, cacheManager()).decode(validToken(jti)))
                .isExactlyInstanceOf(JwtException.class)
                .hasMessageContaining("revocation check failed");

        assertThat(meterRegistry.counter("auth.revocation.check_failed").count())
                .isEqualTo(1.0);
    }

    @Test
    void shouldReportAuthenticationServiceFailureWhenRevocationStoreIsUnavailable() {
        UUID jti = UUID.randomUUID();
        IssuedJwtRepository repo = mock(IssuedJwtRepository.class);
        when(repo.findActive(eq(jti), any())).thenThrow(new RuntimeException("db down"));
        var provider = new JwtAuthenticationProvider(decoder(repo, cacheManager()));

        assertThatThrownBy(() -> provider.authenticate(new BearerTokenAuthenticationToken(validToken(jti))))
                .isInstanceOf(AuthenticationServiceException.class);
    }

    @Test
    void cachedRevokedVerdictShortCircuitsWithoutHittingDb() {
        UUID jti = UUID.randomUUID();
        IssuedJwtRepository repo = mock(IssuedJwtRepository.class);
        CacheManager cm = cacheManager();
        Cache cache = cm.getCache(RevocationAwareJwtDecoder.CACHE_NAME);
        assertNotNull(cache);
        cache.put(jti, new AccessTokenAdmission.Refusal(null));

        RevocationAwareJwtDecoder decoder = decoder(repo, cm);
        assertThatThrownBy(() -> decoder.decode(validToken(jti))).isInstanceOf(JwtException.class);
        verify(repo, never()).findActive(any(), any());
    }

    @Test
    void activeTokenIsNeverCached_alwaysHitsDb() {
        UUID jti = UUID.randomUUID();
        IssuedJwtRepository repo = mock(IssuedJwtRepository.class);
        IssuedJwt row = new IssuedJwt(jti, 42L, NOW, NOW.plus(Duration.ofMinutes(15)));
        when(repo.findActive(eq(jti), any())).thenReturn(Optional.of(row));
        CacheManager cm = cacheManager();

        RevocationAwareJwtDecoder decoder = decoder(repo, cm);
        decoder.decode(validToken(jti));
        decoder.decode(validToken(jti));

        // ACTIVE is never cached — both calls hit the DB, so a revoke is visible within DB lag, not TTL.
        verify(repo, times(2)).findActive(eq(jti), any());
        var cache = cm.getCache(RevocationAwareJwtDecoder.CACHE_NAME);
        assertThat(cache).isNotNull();
        assertThat(cache.get(jti)).isNull();
    }

    @Test
    void revokeAfterActiveDecodeTakesEffectImmediately() {
        UUID jti = UUID.randomUUID();
        IssuedJwtRepository repo = mock(IssuedJwtRepository.class);
        IssuedJwt row = new IssuedJwt(jti, 42L, NOW, NOW.plus(Duration.ofMinutes(15)));
        // First request: active. Second request (after a revoke between requests): gone.
        when(repo.findActive(eq(jti), any())).thenReturn(Optional.of(row)).thenReturn(Optional.empty());
        RevocationAwareJwtDecoder decoder = decoder(repo, cacheManager());

        assertThat(decoder.decode(validToken(jti)).getId()).isEqualTo(jti.toString());
        // The revoke-between-requests verdict must also be a BadJwtException → 401 (see rejectsRevokedJti).
        assertThatThrownBy(() -> decoder.decode(validToken(jti)))
                .isInstanceOf(BadJwtException.class)
                .hasMessageContaining("revoked");
    }

    private static IssuedJwt revokedRow(UUID jti, IssuedJwt.RevokedReason reason) {
        IssuedJwt row = new IssuedJwt(jti, 42L, NOW, NOW.plus(Duration.ofMinutes(15)));
        row.setRevokedAt(NOW.minusSeconds(5));
        row.setRevokedReason(reason);
        return row;
    }

    private List<AuthEventData> recordedEvents() {
        ArgumentCaptor<AuthEventData> captor = ArgumentCaptor.forClass(AuthEventData.class);
        verify(authEventWriter, atLeast(0)).write(captor.capture());
        return captor.getAllValues();
    }

    @Test
    void shouldRetireThePredecessorOnTheSuccessorsFirstUse() {
        UUID successor = UUID.randomUUID();
        UUID predecessor = UUID.randomUUID();
        IssuedJwtRepository repo = mock(IssuedJwtRepository.class);
        IssuedJwt row = new IssuedJwt(successor, 42L, NOW, NOW.plus(Duration.ofMinutes(15)));
        row.setPredecessorJti(predecessor);
        when(repo.findActive(eq(successor), any())).thenReturn(Optional.of(row));
        when(repo.markUsed(eq(successor), any())).thenReturn(1);

        decoder(repo, cacheManager()).decode(validToken(successor));

        verify(repo).revokeOwned(eq(predecessor), eq(42L), any(), eq(IssuedJwt.RevokedReason.ROTATE));
    }

    @Test
    void shouldRefuseASuccessorThatWasRevokedWhileItWasRead() {
        UUID successor = UUID.randomUUID();
        UUID predecessor = UUID.randomUUID();
        IssuedJwtRepository repo = mock(IssuedJwtRepository.class);
        IssuedJwt row = new IssuedJwt(successor, 42L, NOW, NOW.plus(Duration.ofMinutes(15)));
        row.setPredecessorJti(predecessor);
        when(repo.findActive(eq(successor), any())).thenReturn(Optional.of(row));
        when(repo.markUsed(eq(successor), any())).thenReturn(0);

        assertThatThrownBy(() -> decoder(repo, cacheManager()).decode(validToken(successor)))
                .isInstanceOf(BadJwtException.class);
    }

    @Test
    void shouldRecordARotatedBrowserTokenPresentedAgainOnceAsReuse() {
        RequestContextHolder.setRequestAttributes(
                new ServletRequestAttributes(new MockHttpServletRequest("POST", "/api/auth/refresh")));
        UUID jti = UUID.randomUUID();
        IssuedJwtRepository repo = mock(IssuedJwtRepository.class);
        when(repo.findActive(eq(jti), any())).thenReturn(Optional.empty());
        when(repo.findById(jti)).thenReturn(Optional.of(revokedRow(jti, IssuedJwt.RevokedReason.ROTATE)));
        CacheManager cm = cacheManager();

        for (int tab = 0; tab < 3; tab++) {
            assertThatThrownBy(() -> decoder(repo, cm).decode(validToken(jti))).isInstanceOf(BadJwtException.class);
        }

        assertThat(recordedEvents()).singleElement().satisfies(event -> {
            assertThat(event.type()).isEqualTo(AuthEvent.EventType.JWT_REVOKED);
            assertThat(event.result()).isEqualTo(AuthEvent.Result.FAILURE);
            assertThat(event.accountId()).isEqualTo(42L);
            assertThat(event.failureReason()).isEqualTo("browser_token_reuse");
            assertThat(event.details()).doesNotContain(jti.toString());
        });
    }

    @AfterEach
    void clearRequest() {
        RequestContextHolder.resetRequestAttributes();
    }

    @ParameterizedTest
    @EnumSource(
            value = IssuedJwt.RevokedReason.class,
            names = {"ROTATE", "SUPERSEDED"})
    @ExtendWith(OutputCaptureExtension.class)
    void shouldAuditARefreshReplayEvenAfterALateRequestFilledTheRevocationCache(
            IssuedJwt.RevokedReason revokedReason, CapturedOutput output) {
        UUID jti = UUID.randomUUID();
        IssuedJwtRepository repo = mock(IssuedJwtRepository.class);
        when(repo.findActive(eq(jti), any())).thenReturn(Optional.empty());
        when(repo.findById(jti)).thenReturn(Optional.of(revokedRow(jti, revokedReason)));
        RevocationAwareJwtDecoder decoder = decoder(repo, cacheManager());
        String token = validToken(jti);
        String lateReason = revokedReason == IssuedJwt.RevokedReason.ROTATE
                ? "rotated_token_presented"
                : "superseded_token_presented";
        var late = new MockHttpServletRequest("GET", "/api/user");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(late));
        assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(BadJwtException.class);
        assertThat(recordedEvents()).extracting(AuthEventData::failureReason).containsExactly(lateReason);
        assertThat(output.getAll()).doesNotContain("a retired browser token was presented for refresh");

        var replay = new MockHttpServletRequest("POST", "/api/auth/refresh");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(replay));
        assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(BadJwtException.class);
        assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(BadJwtException.class);

        assertThat(recordedEvents())
                .extracting(AuthEventData::failureReason)
                .containsExactly(lateReason, "browser_token_reuse");
        assertThat(output.getAll()).containsOnlyOnce("a retired browser token was presented for refresh; accountId=42");
        verify(repo, times(1)).findActive(any(), any());
    }

    @Test
    void shouldRecordABrowserTokenRevokedForAnotherReason() {
        UUID jti = UUID.randomUUID();
        IssuedJwtRepository repo = mock(IssuedJwtRepository.class);
        when(repo.findActive(eq(jti), any())).thenReturn(Optional.empty());
        when(repo.findById(jti)).thenReturn(Optional.of(revokedRow(jti, IssuedJwt.RevokedReason.LOGOUT)));

        assertThatThrownBy(() -> decoder(repo, cacheManager()).decode(validToken(jti)))
                .isInstanceOf(BadJwtException.class);

        assertThat(recordedEvents()).singleElement().satisfies(event -> {
            assertThat(event.failureReason()).isEqualTo("revoked_token_presented");
            assertThat(event.details()).isEqualTo("{\"revokedReason\":\"LOGOUT\"}");
        });
    }

    @Test
    void shouldRecordOneFailureWhenManyRequestsReplayTheSameBrowserTokenAtOnce() throws Exception {
        UUID jti = UUID.randomUUID();
        IssuedJwtRepository repo = mock(IssuedJwtRepository.class);
        when(repo.findActive(eq(jti), any())).thenReturn(Optional.empty());
        when(repo.findById(jti)).thenReturn(Optional.of(revokedRow(jti, IssuedJwt.RevokedReason.ROTATE)));
        RevocationAwareJwtDecoder decoder = decoder(repo, cacheManager());
        String token = validToken(jti);
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(8)) {
            var calls = IntStream.range(0, 64)
                    .mapToObj(ignored -> pool.submit(() -> {
                        assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
                        RequestContextHolder.setRequestAttributes(
                                new ServletRequestAttributes(new MockHttpServletRequest("POST", "/api/auth/refresh")));
                        try {
                            assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(BadJwtException.class);
                            return true;
                        } finally {
                            RequestContextHolder.resetRequestAttributes();
                        }
                    }))
                    .toList();
            start.countDown();
            for (var call : calls) {
                assertThat(call.get(20, TimeUnit.SECONDS)).isTrue();
            }
        }

        assertThat(recordedEvents()).singleElement().satisfies(event -> {
            assertThat(event.failureReason()).isEqualTo("browser_token_reuse");
            assertThat(event.details()).doesNotContain(token);
        });
    }

    @Test
    void shouldRecordNothingForAnExpiredOrInstalledClientToken() {
        UUID expired = UUID.randomUUID();
        UUID clientToken = UUID.randomUUID();
        IssuedJwtRepository repo = mock(IssuedJwtRepository.class);
        when(repo.findActive(any(), any())).thenReturn(Optional.empty());
        IssuedJwt expiredRow = revokedRow(expired, IssuedJwt.RevokedReason.LOGOUT);
        expiredRow.setExpiresAt(NOW.minusSeconds(1));
        when(repo.findById(expired)).thenReturn(Optional.of(expiredRow));
        IssuedJwt client = revokedRow(clientToken, IssuedJwt.RevokedReason.ROTATE);
        client.setSessionId(UUID.randomUUID());
        when(repo.findById(clientToken)).thenReturn(Optional.of(client));
        RevocationAwareJwtDecoder decoder = decoder(repo, cacheManager());

        assertThatThrownBy(() -> decoder.decode(validToken(expired))).isInstanceOf(BadJwtException.class);
        assertThatThrownBy(() -> decoder.decode(validToken(clientToken))).isInstanceOf(BadJwtException.class);

        assertThat(recordedEvents()).isEmpty();
    }

    @Test
    void shouldAuditAnotherTokenIndependentlyAndReauditAfterTheRefusalCacheExpires() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        IssuedJwtRepository repo = mock(IssuedJwtRepository.class);
        when(repo.findActive(any(), any())).thenReturn(Optional.empty());
        when(repo.findById(first)).thenReturn(Optional.of(revokedRow(first, IssuedJwt.RevokedReason.ROTATE)));
        when(repo.findById(second)).thenReturn(Optional.of(revokedRow(second, IssuedJwt.RevokedReason.LOGOUT)));
        var elapsed = new AtomicLong();
        var cache = new CaffeineCache(
                RevocationAwareJwtDecoder.CACHE_NAME,
                Caffeine.newBuilder()
                        .expireAfterWrite(Duration.ofMinutes(15))
                        .ticker(elapsed::get)
                        .build());
        var manager = new SimpleCacheManager();
        manager.setCaches(List.of(cache));
        manager.initializeCaches();
        RevocationAwareJwtDecoder decoder = decoder(repo, manager);
        String replay = validToken(first);

        assertThatThrownBy(() -> decoder.decode(replay)).isInstanceOf(BadJwtException.class);
        assertThatThrownBy(() -> decoder.decode(replay)).isInstanceOf(BadJwtException.class);
        assertThatThrownBy(() -> decoder.decode(validToken(second))).isInstanceOf(BadJwtException.class);
        assertThat(recordedEvents()).hasSize(2);
        elapsed.set(Duration.ofMinutes(15).toNanos());
        assertThatThrownBy(() -> decoder.decode(replay)).isInstanceOf(BadJwtException.class);

        assertThat(recordedEvents()).hasSize(3);
    }

    /**
     * Algorithm-confusion guard (a): an {@code alg:none} token must be rejected. The decoder pins
     * verification to ES256 via {@code JWSVerificationKeySelector<>(JWSAlgorithm.ES256, …)}; an
     * unsigned ("none") token has no signature to verify and must never be accepted. This fails if
     * the algorithm pin is loosened to allow unsecured JWTs.
     */
    @Test
    void rejectsAlgNoneToken() {
        UUID jti = UUID.randomUUID();
        JWTClaimsSet claims = confusionClaims(jti);
        PlainHeader header = new PlainHeader.Builder().type(JOSEObjectType.JWT).build();
        String unsigned = new PlainJWT(header, claims).serialize();

        IssuedJwtRepository repo = mock(IssuedJwtRepository.class);
        assertThatThrownBy(() -> decoder(repo, cacheManager()).decode(unsigned)).isInstanceOf(JwtException.class);
    }

    /**
     * Algorithm-confusion guard (b): the classic RS/ES→HS downgrade. An attacker who knows the EC
     * <em>public</em> key (it is public by design — published at {@code /.well-known/jwks.json}) tries
     * to forge a token by using the public-key bytes as an HMAC (HS256) shared secret. A decoder that
     * resolved the verification key by {@code kid} without pinning the algorithm family would verify
     * the HMAC with the very bytes the attacker used and accept the forgery. Pinning the
     * {@code JWSVerificationKeySelector} to ES256 rejects the HS256 header outright. This fails if the
     * pin is loosened to accept HMAC algorithms.
     */
    @Test
    void rejectsHs256TokenSignedWithEcPublicKeyAsHmacSecret() throws Exception {
        UUID jti = UUID.randomUUID();
        // The public key bytes — exactly what a JWKS exposes — abused as the HMAC secret.
        byte[] publicKeyBytes = signingKey.toECPublicKey().getEncoded();
        JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.HS256)
                .keyID(signingKey.getKeyID())
                .build();
        SignedJWT forged = new SignedJWT(header, confusionClaims(jti));
        forged.sign(new MACSigner(publicKeyBytes));
        String token = forged.serialize();

        IssuedJwtRepository repo = mock(IssuedJwtRepository.class);
        assertThatThrownBy(() -> decoder(repo, cacheManager()).decode(token)).isInstanceOf(JwtException.class);
    }

    /** Claims that are valid in every dimension except the (forged) signing algorithm. */
    private JWTClaimsSet confusionClaims(UUID jti) {
        Instant exp = NOW.plus(Duration.ofMinutes(15));
        return new JWTClaimsSet.Builder()
                .issuer(ISSUER.toString())
                .subject("42")
                .audience(AUDIENCE)
                .jwtID(jti.toString())
                .issueTime(Date.from(exp.minus(Duration.ofMinutes(30))))
                .expirationTime(Date.from(exp))
                .build();
    }
}
