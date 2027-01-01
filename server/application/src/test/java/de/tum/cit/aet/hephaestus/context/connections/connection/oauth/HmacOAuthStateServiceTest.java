package de.tum.cit.aet.hephaestus.context.connections.connection.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountIssuanceHolds;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectAttempt;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectAttempts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SignedState;
import de.tum.cit.aet.hephaestus.context.sync.MutableClock;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceRoots;
import de.tum.cit.aet.hephaestus.platform.telemetry.logging.LogCapture;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.env.Environment;
import org.springframework.mock.env.MockEnvironment;

class HmacOAuthStateServiceTest extends BaseUnitTest {

    private static final String SECRET = "unit-test-secret-with-enough-entropy-32b";
    private static final Instant NOW = Instant.parse("2026-11-11T12:00:00.123456789Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private static HmacOAuthStateService configuredService(@Nullable String oauthSecret, boolean production) {
        OAuthStateProperties properties =
                new OAuthStateProperties(oauthSecret, Duration.ofMinutes(10), Duration.ofDays(7));
        Environment environment = mock(Environment.class);
        if (oauthSecret == null || oauthSecret.isBlank()) {
            when(environment.matchesProfiles("prod")).thenReturn(production);
        }
        return new HmacOAuthStateService(properties, environment, null, CLOCK);
    }

    @ParameterizedTest
    @ValueSource(strings = {"specs", "cds-training"})
    void shouldUseEphemeralArtifactSecretsInsteadOfKnownPlaceholders(String profile) {
        var environment = new MockEnvironment();
        environment.setActiveProfiles(profile);
        var properties = new OAuthStateProperties(null, Duration.ofMinutes(10), Duration.ofDays(7));
        try (var logs = new LogCapture(HmacOAuthStateService.class)) {
            var first = new HmacOAuthStateService(properties, environment, null, CLOCK);
            var second = new HmacOAuthStateService(properties, environment, null, CLOCK);
            String state = first.issue(42L, IntegrationKind.GITHUB, 7L).value();
            assertThat(first.consume(state).workspaceId()).isEqualTo(42L);
            assertThatThrownBy(() -> second.consume(state)).isInstanceOf(IllegalArgumentException.class);
            assertThat(logs.messagesAtLeast(Level.WARN)).isEmpty();
        }
        environment.setActiveProfiles(profile, "prod");
        assertThatThrownBy(() -> new HmacOAuthStateService(properties, environment, null, CLOCK))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void shouldReportTheLastMomentAtWhichItAcceptsAState() {
        SignedState issued = configuredService(SECRET, true).issue(42L, IntegrationKind.SLACK, 7L);
        String state = issued.value();
        Instant expiry = issued.expiresAt();

        assertThat(expiry).isEqualTo(Instant.parse("2026-11-11T12:10:00Z"));
        assertThat(serviceAt(expiry).consume(state).workspaceId()).isEqualTo(42L);
        assertThatThrownBy(() -> serviceAt(expiry.plusMillis(1)).consume(state)).hasMessageContaining("expired");
    }

    private static HmacOAuthStateService serviceAt(Instant now) {
        return HmacOAuthStateService.withoutNonceStore(
                SECRET, Duration.ofMinutes(10), Clock.fixed(now, ZoneOffset.UTC));
    }

    @Test
    void shouldSignWithTheConfiguredSecret() {
        HmacOAuthStateService issuer = configuredService(SECRET, true);
        HmacOAuthStateService verifier = HmacOAuthStateService.withoutNonceStore(SECRET, Duration.ofMinutes(10), CLOCK);

        assertThat(verifier.consume(
                                issuer.issue(42L, IntegrationKind.GITHUB, 7L).value())
                        .workspaceId())
                .isEqualTo(42L);
    }

    @Test
    void shouldRejectMissingProductionSecret() {
        assertThatThrownBy(() -> configuredService(null, true))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Production needs it for the OAuth state HMAC.");
    }

    @Test
    void shouldGenerateIndependentEphemeralSecretsOutsideProduction() {
        HmacOAuthStateService first = configuredService(null, false);
        HmacOAuthStateService second = configuredService(null, false);
        String state = first.issue(42L, IntegrationKind.GITHUB, 7L).value();

        assertThatThrownBy(() -> second.consume(state))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("signature of the OAuth state is not correct");
    }

    @Test
    void rejectsCorrectlySignedLegacyNumericLogin() throws Exception {
        assertIncorrectFormat(
                "42|GITHUB|" + NOW.getEpochSecond() + "|nonce|NDI", "The OAuth state has an incorrect format.");
    }

    @Test
    void shouldRefuseASignedStateThatNamesNoAccount() throws Exception {
        assertIncorrectFormat(
                "v3|42|GITHUB|" + NOW.getEpochSecond() + "|nonce||",
                "The actor value of the OAuth state has an incorrect format.");
    }

    private static void assertIncorrectFormat(String payload, String message) throws Exception {
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        var encoder = Base64.getUrlEncoder().withoutPadding();
        String signature = encoder.encodeToString(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
        String state = encoder.encodeToString((payload + "|" + signature).getBytes(StandardCharsets.UTF_8));
        var service = HmacOAuthStateService.withoutNonceStore(SECRET, Duration.ofMinutes(10), CLOCK);
        assertThatThrownBy(() -> service.consume(state))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage(message);
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1})
    void rejectsInvalidAccountReference(long accountId) {
        var service = HmacOAuthStateService.withoutNonceStore(SECRET, Duration.ofMinutes(10), CLOCK);
        assertThatThrownBy(() -> service.issue(42, IntegrationKind.GITHUB, accountId))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("The actor value of the OAuth state has an incorrect format.");
    }

    @Test
    void shouldBindTheChosenAppToTheSingleUseState() {
        var service =
                HmacOAuthStateService.withNonceStore(SECRET, Duration.ofMinutes(10), new InMemoryNonceStore(), CLOCK);
        UUID app = UUID.randomUUID();
        String state = service.issue(42, IntegrationKind.FIGMA, 7, app).value();
        String decoded = new String(Base64.getUrlDecoder().decode(state), StandardCharsets.UTF_8);
        String changed = Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(
                        decoded.replace(app.toString(), UUID.randomUUID().toString())
                                .getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> service.consume(changed)).isInstanceOf(IllegalArgumentException.class);
        assertThat(service.consume(state).appId()).isEqualTo(app);
        assertThatThrownBy(() -> service.consume(state)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void issuedStateRoundTrips() {
        HmacOAuthStateService svc = HmacOAuthStateService.withoutNonceStore(SECRET, Duration.ofMinutes(10), CLOCK);
        String state = svc.issue(42L, IntegrationKind.GITHUB, 7L).value();

        ConnectAttempt binding = svc.consume(state);
        assertThat(binding.workspaceId()).isEqualTo(42L);
        assertThat(binding.kind()).isEqualTo(IntegrationKind.GITHUB);
        assertThat(binding.issuedAt()).isEqualTo(NOW.truncatedTo(ChronoUnit.SECONDS));
    }

    @Test
    void differentInvocationsProduceDifferentStates() {
        HmacOAuthStateService svc = HmacOAuthStateService.withoutNonceStore(SECRET, Duration.ofMinutes(10), CLOCK);
        String a = svc.issue(1L, IntegrationKind.SLACK, 7L).value();
        String b = svc.issue(1L, IntegrationKind.SLACK, 7L).value();
        assertThat(a).isNotEqualTo(b);
    }

    @Test
    void tamperedStateRejected() {
        HmacOAuthStateService svc = HmacOAuthStateService.withoutNonceStore(SECRET, Duration.ofMinutes(10), CLOCK);
        String state = svc.issue(42L, IntegrationKind.GITHUB, 7L).value();
        String tampered = state.substring(0, state.length() - 2) + "AA";
        assertThatThrownBy(() -> svc.consume(tampered)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void issuedWithDifferentSecretRejected() {
        HmacOAuthStateService a = HmacOAuthStateService.withoutNonceStore(SECRET, Duration.ofMinutes(10), CLOCK);
        HmacOAuthStateService b = HmacOAuthStateService.withoutNonceStore(
                "another-secret-of-equivalent-length-xx", Duration.ofMinutes(10), CLOCK);
        String state = a.issue(42L, IntegrationKind.GITHUB, 7L).value();
        assertThatThrownBy(() -> b.consume(state))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("signature of the OAuth state is not correct");
    }

    @Test
    void blankSecretRejectedAtConstruction() {
        assertThatThrownBy(() -> HmacOAuthStateService.withoutNonceStore("", Duration.ofMinutes(10), CLOCK))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> HmacOAuthStateService.withoutNonceStore(null, Duration.ofMinutes(10), CLOCK))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void blankStateRejected() {
        HmacOAuthStateService svc = HmacOAuthStateService.withoutNonceStore(SECRET, Duration.ofMinutes(10), CLOCK);
        assertThatThrownBy(() -> svc.consume("")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> svc.consume(null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void actorAccountIdRoundTripsThroughHmacPayload() {
        HmacOAuthStateService svc = HmacOAuthStateService.withoutNonceStore(SECRET, Duration.ofMinutes(10), CLOCK);
        String state = svc.issue(42L, IntegrationKind.SLACK, 42L).value();

        ConnectAttempt binding = svc.consume(state);
        assertThat(binding.workspaceId()).isEqualTo(42L);
        assertThat(binding.kind()).isEqualTo(IntegrationKind.SLACK);
        assertThat(binding.actorAccountId()).isEqualTo(42L);
    }

    @Test
    void shouldRoundTripLargestAccountId() {
        HmacOAuthStateService svc = HmacOAuthStateService.withoutNonceStore(SECRET, Duration.ofMinutes(10), CLOCK);
        long actor = Long.MAX_VALUE;
        String state = svc.issue(42L, IntegrationKind.SLACK, actor).value();
        assertThat(svc.consume(state).actorAccountId()).isEqualTo(actor);
    }

    @Test
    void tamperedActorSegmentRejectedByHmac() {
        HmacOAuthStateService svc = HmacOAuthStateService.withoutNonceStore(SECRET, Duration.ofMinutes(10), CLOCK);
        String state = svc.issue(42L, IntegrationKind.GITHUB, 42L).value();
        // Flipping a base64 char in the payload (not the signature) MUST still fail —
        // the actor segment is part of the signed payload.
        String tampered = state.substring(0, 4) + "AAAA" + state.substring(8);
        assertThatThrownBy(() -> svc.consume(tampered)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("nonce store wired: first consume wins, second is rejected as already used")
    void singleUseEnforcedWithNonceStore() {
        InMemoryNonceStore store = new InMemoryNonceStore();
        HmacOAuthStateService svc = HmacOAuthStateService.withNonceStore(SECRET, Duration.ofMinutes(10), store, CLOCK);
        String state = svc.issue(42L, IntegrationKind.GITHUB, 7L).value();

        // First consume: legit.
        ConnectAttempt binding = svc.consume(state);
        assertThat(binding.workspaceId()).isEqualTo(42L);

        // Second consume of the same state must be rejected — even though HMAC + TTL
        // still validate. This is the load-bearing replay guard.
        assertThatThrownBy(() -> svc.consume(state))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("This connection request was already used. Start the connection again.");
    }

    @Test
    @DisplayName("nonce store: every issue writes a row; consume flips it exactly once")
    void singleUseHonoursPersistence() {
        InMemoryNonceStore store = new InMemoryNonceStore();
        HmacOAuthStateService svc = HmacOAuthStateService.withNonceStore(SECRET, Duration.ofMinutes(10), store, CLOCK);
        svc.issue(1L, IntegrationKind.GITHUB, 7L);
        svc.issue(1L, IntegrationKind.GITHUB, 7L);
        assertThat(store.size()).isEqualTo(2);
    }

    @Test
    @DisplayName("nonce store: HMAC failure is detected BEFORE the store is touched")
    void hmacFailureNeverConsumesNonce() {
        InMemoryNonceStore store = new InMemoryNonceStore();
        HmacOAuthStateService svc = HmacOAuthStateService.withNonceStore(SECRET, Duration.ofMinutes(10), store, CLOCK);
        String state = svc.issue(42L, IntegrationKind.GITHUB, 7L).value();
        String tampered = state.substring(0, state.length() - 2) + "AA";

        assertThatThrownBy(() -> svc.consume(tampered)).isInstanceOf(IllegalArgumentException.class);
        // The nonce row must NOT have been consumed — the legitimate caller should
        // still be able to use the real state.
        assertThat(store.consumedCount()).isEqualTo(0);
        ConnectAttempt b = svc.consume(state);
        assertThat(b.workspaceId()).isEqualTo(42L);
    }

    @ParameterizedTest
    @CsvSource({"-1, true", "0, true", "1, false"})
    void shouldRespectTheExactExpiryBoundaryWithoutConsumingExpiredNonces(long nanosFromExpiry, boolean accepted) {
        var store = new InMemoryNonceStore();
        var ttl = Duration.ofMinutes(10);
        var expiry = NOW.truncatedTo(ChronoUnit.SECONDS).plus(ttl);
        var clock = new MutableClock(NOW, ZoneOffset.UTC);
        var service = HmacOAuthStateService.withNonceStore(SECRET, ttl, store, clock);
        String state = service.issue(42L, IntegrationKind.GITHUB, 7L).value();
        clock.advance(Duration.between(NOW, expiry).plusNanos(nanosFromExpiry));

        if (accepted) {
            assertThat(service.consume(state).workspaceId()).isEqualTo(42L);
            assertThat(store.consumedCount()).isEqualTo(1);
        } else {
            assertThatThrownBy(() -> service.consume(state))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("expired");
            assertThat(store.consumedCount()).isEqualTo(0);
        }
    }

    private static final class InMemoryNonceStore extends OAuthStateNonceStore {

        private final Map<String, Boolean> consumed = new ConcurrentHashMap<>();

        InMemoryNonceStore() {
            super(
                    mock(OAuthStateNonceRepository.class),
                    mock(ConnectAttempts.class),
                    mock(WorkspaceRoots.class),
                    mock(AccountIssuanceHolds.class));
        }

        @Override
        public ConnectAttempt boundAttempt(String nonce, ConnectAttempt verified) {
            return verified;
        }

        @Override
        public void issue(
                @Nullable String nonce, long workspaceId, IntegrationKind kind, Instant issuedAt, long actorAccountId) {
            if (nonce == null) return;
            consumed.putIfAbsent(nonce, false);
        }

        @Override
        public boolean tryConsume(@Nullable String nonce, ConnectAttempt binding) {
            if (nonce == null) return false;
            Boolean prior = consumed.get(nonce);
            if (prior == null || prior) return false;
            return consumed.replace(nonce, false, true);
        }

        int size() {
            return consumed.size();
        }

        int consumedCount() {
            int n = 0;
            for (Boolean c : consumed.values()) if (c) n++;
            return n;
        }
    }
}
