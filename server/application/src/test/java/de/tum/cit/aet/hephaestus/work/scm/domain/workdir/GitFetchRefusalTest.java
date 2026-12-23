package de.tum.cit.aet.hephaestus.work.scm.domain.workdir;

import static de.tum.cit.aet.hephaestus.connections.provider.GitCredentialFixtures.signIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.fabric.FabricLayout;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager.RepositoryFetchException;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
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

    private final List<Boolean> signedIn = new CopyOnWriteArrayList<>();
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

        assertThat(failure.refused()).isTrue();
        assertThat(signedIn)
                .as("the refusal answers a request with the credential")
                .contains(true);
    }

    @ParameterizedTest
    @ValueSource(ints = {429, 500, 502, 503})
    void shouldNotCallALimitOrAFaultOfTheServerARefusal(int code) {
        server.createContext("/", exchange -> answer(exchange, code));

        assertThat(fetch().refused()).isFalse();
    }

    @Test
    void shouldNotCallABrokenConnectionARefusalAlthoughTheServerAskedForTheCredentialBefore() {
        server.createContext("/", exchange -> {
            if (signsIn(exchange)) exchange.close();
            else answer(exchange, 401);
        });

        var failure = fetch();

        assertThat(signedIn).contains(true);
        assertThat(failure.refused()).isFalse();
    }

    @Test
    void shouldNotCallAServerThatIsAwayARefusal() {
        server.stop(0);

        assertThat(fetch().refused()).isFalse();
    }

    @Test
    void shouldNotCarryTheTokenInTheFailure() {
        server.createContext("/", exchange -> answer(exchange, 401));

        var failure = fetch();

        for (Throwable cause = failure; cause != null; cause = cause.getCause())
            assertThat(cause.toString()).doesNotContain(TOKEN);
    }

    private RepositoryFetchException fetch() {
        int port = server.getAddress().getPort();
        var git = new GitRepositoryManager(
                new GitRepositoryProperties(true, 2, 1L << 30, 1L << 40),
                new GitRepositoryLockManager(),
                new FabricLayout(temporary.resolve("fabric").toString()),
                GitTransportFixtures.simulator(port),
                new SimpleMeterRegistry(),
                5,
                Duration.ofSeconds(5));
        return catchThrowableOfType(
                RepositoryFetchException.class,
                () -> git.ensureRepository(KEY, "http://127.0.0.1:" + port + "/team/repository.git", signIn(TOKEN)));
    }

    private boolean signsIn(HttpExchange exchange) {
        boolean credential = exchange.getRequestHeaders().containsKey("Authorization");
        signedIn.add(credential);
        return credential;
    }

    private static void answer(HttpExchange exchange, int code) throws IOException {
        if (code == 401) exchange.getResponseHeaders().set("WWW-Authenticate", "Basic realm=\"Git\"");
        exchange.sendResponseHeaders(code, -1);
        exchange.close();
    }
}
