package de.tum.cit.aet.hephaestus.connections.provider.github.credential;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.Capability;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.CapabilityImplementation;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationSuspendedException;
import de.tum.cit.aet.hephaestus.connections.provider.github.client.GitHubCallsFixture;
import de.tum.cit.aet.hephaestus.connections.provider.github.client.GitHubProperties;
import de.tum.cit.aet.hephaestus.platform.errors.TransientFailure;
import de.tum.cit.aet.hephaestus.platform.errors.TransientFailures;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.PinnedParks;
import de.tum.cit.aet.hephaestus.work.sync.MutableClock;
import java.io.UncheckedIOException;
import java.security.KeyPairGenerator;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.SocketEffect;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.util.UriComponentsBuilder;
import reactor.core.publisher.Mono;

class GitHubAppTokenServiceTest extends BaseUnitTest {

    private final AtomicInteger mints = new AtomicInteger();

    /** GitHub answers each mint after a moment, as a real call waits on the network. */
    private GitHubAppTokenService service() throws Exception {
        return service(WebClient.builder().exchangeFunction(request -> {
            mints.incrementAndGet();
            return Mono.delay(Duration.ofMillis(50)).map(_ -> token("ghs_test", Duration.ofHours(1)));
        }));
    }

    private static ClientResponse token(String token, Duration validity) {
        return ClientResponse.create(HttpStatus.CREATED)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .body("{\"token\":\"" + token + "\",\"expires_at\":\""
                        + Instant.now().plus(validity) + "\"}")
                .build();
    }

    private static GitHubAppTokenService service(WebClient.Builder github) throws Exception {
        return service(github, Clock.systemUTC());
    }

    private static GitHubAppTokenService service(WebClient.Builder github, Clock clock) throws Exception {
        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        String pem = "-----BEGIN PRIVATE KEY-----\n"
                + Base64.getMimeEncoder()
                        .encodeToString(generator.generateKeyPair().getPrivate().getEncoded())
                + "\n-----END PRIVATE KEY-----\n";
        return new GitHubAppTokenService(
                new GitHubProperties(new GitHubProperties.App(7, null, pem, null, null, null)),
                github,
                GitHubCallsFixture.limits(clock));
    }

    /** Callers on virtual threads mint a token; no park while it is minted may pin one to its carrier. */
    @Test
    void shouldMintATokenWithoutPinningTheVirtualThreadThatAsks() throws Exception {
        var tokens = service();

        assertThat(PinnedParks.during(
                        () -> assertThat(tokens.installationToken(11)).isEqualTo("ghs_test")))
                .as("pinned parks while the token was minted")
                .isEmpty();
        assertThat(tokens.installationToken(11)).as("the cached token").isEqualTo("ghs_test");
        assertThat(mints).hasValue(1);
    }

    /** The manifest declares TOKEN_REFRESH for GitHub. This is the action behind it. */
    @Test
    void shouldAnswerWithANewTokenWhenTheOldOneIsAboutToEnd() throws Exception {
        var validity = new AtomicReference<>(Duration.ofSeconds(20));
        var tokens = service(WebClient.builder()
                .exchangeFunction(request -> Mono.just(token("ghs_" + mints.incrementAndGet(), validity.get()))));
        String ending = tokens.installationToken(11);

        validity.set(Duration.ofHours(1));
        String renewed = tokens.installationToken(11);

        assertThat(renewed).isNotEqualTo(ending).isEqualTo("ghs_" + mints.get());
        assertThat(tokens.installationToken(11)).as("the new token is kept").isEqualTo(renewed);
        CapabilityImplementation declared = tokens;
        assertThat(declared.kind()).isEqualTo(IntegrationKind.GITHUB);
        assertThat(declared.capability()).isEqualTo(Capability.TOKEN_REFRESH);
    }

    /** GitHub lists the installations of the App in pages of 100; an account may be on any page. */
    @Test
    void shouldFindAnInstallationOnAnyPageByTheAccountId() throws Exception {
        List<String> pages = new ArrayList<>();
        var tokens = service(WebClient.builder().exchangeFunction(request -> {
            String query = Objects.requireNonNull(request.url().getQuery());
            pages.add(query);
            int page = Integer.parseInt(Objects.requireNonNull(UriComponentsBuilder.fromUri(request.url())
                    .build()
                    .getQueryParams()
                    .getFirst("page")));
            // Page 1 is full with accounts 1 to 100, page 2 holds accounts 101 and 102.
            int first = page == 1 ? 1 : 101;
            int count = page == 1 ? 100 : page == 2 ? 2 : 0;
            String body = IntStream.range(first, first + count)
                    .mapToObj(id -> "{\"id\":" + (1000 + id) + ",\"account\":{\"id\":" + id + "}}")
                    .collect(Collectors.joining(",", "[", "]"));
            return Mono.just(ClientResponse.create(HttpStatus.OK)
                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                    .body(body)
                    .build());
        }));

        assertThat(tokens.installedOnAccount(102)).isTrue();
        assertThat(pages).containsExactly("per_page=100&page=1", "per_page=100&page=2");

        pages.clear();
        assertThat(tokens.installedOnAccount(7_000))
                .as("a short page ends the list")
                .isFalse();
        assertThat(pages).hasSize(2);
    }

    /** GitHub sends 403 for a suspended installation, and also when it limits the App. */
    @Test
    void shouldCallAnInstallationSuspendedOnlyWhenTheRefusalIsNoLimit() throws Exception {
        var limited = new AtomicBoolean(true);
        var clock = MutableClock.atFixedInstant();
        var tokens = service(
                WebClient.builder().exchangeFunction(_ -> {
                    var refusal = ClientResponse.create(HttpStatus.FORBIDDEN);
                    if (limited.get()) refusal.header(HttpHeaders.RETRY_AFTER, "60");
                    return Mono.just(refusal.build());
                }),
                clock);

        assertThatThrownBy(() -> tokens.installationToken(11))
                .isNotInstanceOf(InstallationSuspendedException.class)
                .isInstanceOf(TransientFailure.class);
        assertThat(tokens.isInstallationMarkedSuspended(11)).isFalse();

        limited.set(false);
        clock.advance(Duration.ofSeconds(60));
        assertThatThrownBy(() -> tokens.installationToken(11)).isInstanceOf(InstallationSuspendedException.class);
        assertThat(tokens.isInstallationMarkedSuspended(11)).isTrue();
    }

    /** Such an answer has the status of a success, so it says nothing about the access of the workspace. */
    @Test
    void shouldFailAsAnOutageWhenTheAnswerWithTheTokenBreaksOff() throws Exception {
        try (var github = new MockWebServer()) {
            github.start();
            github.enqueue(new MockResponse.Builder()
                    .code(201)
                    .setHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                    .body("{\"token\":\"" + "a".repeat(100_000) + "\"}")
                    .onResponseBody(new SocketEffect.CloseSocket())
                    .build());
            var tokens = service(WebClient.builder()
                    .filter((request, next) -> next.exchange(ClientRequest.from(request)
                            .url(github.url("/token").uri())
                            .build())));

            assertThatThrownBy(() -> tokens.installationToken(11))
                    .satisfies(failure ->
                            assertThat(TransientFailures.isTransient(failure)).isTrue());
        }
    }

    @Test
    void shouldReportNoAnswerWhenGitHubRefusesTheList() throws Exception {
        var tokens = service(WebClient.builder()
                .exchangeFunction(_ ->
                        Mono.just(ClientResponse.create(HttpStatus.BAD_GATEWAY).build())));

        assertThatThrownBy(() -> tokens.installedOnAccount(1)).isInstanceOf(UncheckedIOException.class);
    }
}
