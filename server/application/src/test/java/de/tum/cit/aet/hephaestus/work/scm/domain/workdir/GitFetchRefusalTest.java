package de.tum.cit.aet.hephaestus.work.scm.domain.workdir;

import static de.tum.cit.aet.hephaestus.connections.provider.GitCredentialFixtures.signIn;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import de.tum.cit.aet.hephaestus.connections.provider.GitCredential;
import de.tum.cit.aet.hephaestus.connections.provider.GitRefusal;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.fabric.FabricLayout;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager.RepositoryFetchException;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.eclipse.jgit.transport.CredentialsProvider;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** A fetch that the Git server refused is told apart from a server that is down, by the code of its answer. */
class GitFetchRefusalTest extends BaseUnitTest {
    private static final RepositoryKey KEY = new RepositoryKey(1L, 42L);
    private static final String TOKEN = "token-that-nobody-prints";

    @TempDir
    Path temporary;

    private final GitRepositoryLockManager locks = new GitRepositoryLockManager();
    private final List<Boolean> signedIn = new CopyOnWriteArrayList<>();
    private final Set<String> tokens = Collections.synchronizedSet(new LinkedHashSet<>());
    private HttpServer server;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 403, 404})
    void shouldSayThatTheServerRefusedTheFetch(int code) {
        server.createContext("/", exchange -> {
            boolean credential = signsIn(exchange);
            answer(exchange, credential ? code : 401);
        });

        var failure = fetch();

        assertThat(failure.refusal()).isEqualTo(GitRefusal.Reason.REPOSITORY);
        assertThat(failure).hasCauseInstanceOf(GitAPIException.class);
        assertThat(signedIn)
                .as("the refusal answers a request with the credential")
                .contains(true);
    }

    @ParameterizedTest
    @ValueSource(ints = {429, 500, 502, 503})
    void shouldNotCallALimitOrAFaultOfTheServerARefusal(int code) {
        server.createContext("/", exchange -> answer(exchange, code));

        assertThat(fetch().refusal()).isNull();
    }

    @Test
    void shouldNotCallABrokenConnectionARefusalAlthoughTheServerAskedForTheCredentialBefore() {
        server.createContext("/", exchange -> {
            if (signsIn(exchange)) exchange.close();
            else answer(exchange, 401);
        });

        var failure = fetch();

        assertThat(signedIn).contains(true);
        assertThat(failure.refusal()).isNull();
    }

    @Test
    void shouldNotCallAServerThatIsAwayARefusal() {
        server.stop(0);

        assertThat(fetch().refusal()).isNull();
    }

    @Test
    void shouldNotCarryTheTokenInTheFailure() {
        server.createContext("/", exchange -> answer(exchange, 401));

        var failure = fetch();

        for (Throwable cause = failure; cause != null; cause = cause.getCause())
            assertThat(cause.toString()).doesNotContain(TOKEN);
    }

    @Test
    void shouldFetchOnceMoreWithTheTokenThatTheConnectionHasNow() {
        server.createContext("/", exchange -> answer(exchange, token(exchange) == null ? 401 : 403));
        var third = signIn("third");
        var second = signIn("second", new GitRefusal.Renewed(third));

        var failure = fetch(signIn("first", new GitRefusal.Renewed(second)));

        assertThat(tokens).containsExactly("first", "second");
        assertThat(failure.refusal()).isEqualTo(GitRefusal.Reason.UNKNOWN);
    }

    @Test
    void shouldGiveTheReasonOfTheSecondRefusal() {
        server.createContext("/", exchange -> answer(exchange, token(exchange) == null ? 401 : 403));

        var failure =
                fetch(signIn("first", new GitRefusal.Renewed(signIn("second", GitRefusal.Reason.GIT_PERMISSION))));

        assertThat(failure.refusal()).isEqualTo(GitRefusal.Reason.GIT_PERMISSION);
    }

    /** The question goes to the provider and can take seconds, so other readers must reach the mirror meanwhile. */
    @Test
    void shouldAskForTheReasonWithoutTheLockOfTheMirror() {
        server.createContext("/", exchange -> answer(exchange, 401));
        var asked = new AtomicBoolean();
        var signIn = signIn(TOKEN);

        fetch(new GitCredential() {
            @Override
            public @Nullable CredentialsProvider signIn() {
                return signIn.signIn();
            }

            @Override
            public GitRefusal afterRefusal() {
                assertThat(CompletableFuture.supplyAsync(() -> locks.withWriteLock(KEY, () -> true)))
                        .succeedsWithin(Duration.ofSeconds(5));
                asked.set(true);
                return GitRefusal.Reason.UNKNOWN;
            }
        });

        assertThat(asked).isTrue();
    }

    private RepositoryFetchException fetch() {
        return fetch(signIn(TOKEN, GitRefusal.Reason.REPOSITORY));
    }

    private RepositoryFetchException fetch(GitCredential credential) {
        int port = server.getAddress().getPort();
        var git = new GitRepositoryManager(
                new GitRepositoryProperties(true, 2, 1L << 30, 1L << 40),
                locks,
                new FabricLayout(temporary.resolve("fabric").toString()),
                GitTransportFixtures.simulator(port),
                new SimpleMeterRegistry(),
                5,
                Duration.ofSeconds(5));
        return catchThrowableOfType(
                RepositoryFetchException.class,
                () -> git.ensureRepository(KEY, "http://127.0.0.1:" + port + "/team/repository.git", credential));
    }

    private boolean signsIn(HttpExchange exchange) {
        boolean credential = token(exchange) != null;
        signedIn.add(credential);
        return credential;
    }

    private @Nullable String token(HttpExchange exchange) {
        String basic = exchange.getRequestHeaders().getFirst("Authorization");
        if (basic == null) return null;
        String signIn = new String(Base64.getDecoder().decode(basic.substring("Basic ".length())), UTF_8);
        String token = signIn.substring(signIn.indexOf(':') + 1);
        tokens.add(token);
        return token;
    }

    private static void answer(HttpExchange exchange, int code) throws IOException {
        if (code == 401) exchange.getResponseHeaders().set("WWW-Authenticate", "Basic realm=\"Git\"");
        exchange.sendResponseHeaders(code, -1);
        exchange.close();
    }
}
