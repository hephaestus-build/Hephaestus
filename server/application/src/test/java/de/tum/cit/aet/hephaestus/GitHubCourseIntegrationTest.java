package de.tum.cit.aet.hephaestus;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.restclient.RestClientCustomizer;
import org.springframework.boot.restclient.RestTemplateCustomizer;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webclient.WebClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.reactive.function.client.ClientRequest;

/** Requires the browser suite's installed Node dependencies and a real workerd executable. */
@Tag("live")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.config.additional-location=classpath:application-test.yml,classpath:application-e2e.yml",
            "hephaestus.background-work.enabled=true",
            "hephaestus.auth.login-providers.github.client-id=course",
            "hephaestus.auth.login-providers.github.client-secret=course-client-secret",
            "hephaestus.workspace.creation-policy=ADMIN_ONLY",
            "hephaestus.integration.github.app.id=1",
            "hephaestus.integration.github.app.installation-url=https://github.com/apps/course/installations/new",
            "hephaestus.integration.github.app.client-id=course",
            "hephaestus.integration.github.app.client-secret=course-client-secret",
            "HEPHAESTUS_EVIDENCE_BUCKET=evidence",
            "HEPHAESTUS_EVIDENCE_REGION=us-east-1",
            "HEPHAESTUS_EVIDENCE_ACCESS_KEY=stand-in",
            "HEPHAESTUS_EVIDENCE_SECRET_KEY=stand-in"
        })
@ActiveProfiles("e2e")
class GitHubCourseIntegrationTest {
    private static final String TOKEN = "course-runtime-credential-for-an-isolated-test";
    private static final String SECRET = "course-webhook-credential-for-an-isolated-test";
    private static final String LOCAL = "http://127.0.0.1:";
    private static final int GITHUB = port();
    private static final int CALLBACK = port();
    private static final int RUNTIME = port();
    private static final int BUCKET = port();

    private static int port() {
        try (var socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            return socket.getLocalPort();
        } catch (IOException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) throws GeneralSecurityException {
        var database = PostgreSQLTestContainer.createApplicationDatabase("github_course");
        registry.add("spring.liquibase.enabled", () -> false);
        registry.add("spring.datasource.url", database::jdbcUrl);
        registry.add("spring.datasource.username", database::username);
        registry.add("spring.datasource.password", database::password);
        var key = KeyPairGenerator.getInstance("RSA").generateKeyPair().getPrivate();
        var pem = "-----BEGIN PRIVATE KEY-----\n" + Base64.getMimeEncoder().encodeToString(key.getEncoded())
                + "\n-----END PRIVATE KEY-----";
        registry.add("hephaestus.integration.github.app.private-key", () -> pem);
        registry.add("hephaestus.integration.github.webhook-secret", () -> SECRET);
        registry.add("hephaestus.runtime.token", () -> TOKEN);
        registry.add("hephaestus.runtime.url", () -> LOCAL + RUNTIME);
        registry.add("hephaestus.runtime.port", () -> CALLBACK);
        registry.add("HEPHAESTUS_EVIDENCE_ENDPOINT", () -> LOCAL + BUCKET);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class RecordedGitHub {
        private static URI endpoint(URI uri) {
            if (!Set.of("github.com", "api.github.com").contains(uri.getHost())) return uri;
            return URI.create(
                    LOCAL + GITHUB + uri.getRawPath() + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery()));
        }

        private static final ClientHttpRequestInterceptor GITHUB_HTTP = (request, body, next) -> {
            var url = endpoint(request.getURI());
            if (url.equals(request.getURI())) return next.execute(request, body);
            var replay = new SimpleClientHttpRequestFactory().createRequest(url, request.getMethod());
            replay.getHeaders().putAll(request.getHeaders());
            if (body.length > 0) replay.getBody().write(body);
            return replay.execute();
        };

        @Bean
        RestClientCustomizer githubToken() {
            return builder -> builder.requestInterceptor(GITHUB_HTTP);
        }

        @Bean
        @SuppressWarnings("removal")
        RestTemplateCustomizer githubProfile() {
            return template -> template.getInterceptors().add(GITHUB_HTTP);
        }

        @Bean
        WebClientCustomizer githubNetwork() {
            return builder -> builder.filter((request, next) -> next.exchange(
                    ClientRequest.from(request).url(endpoint(request.url())).build()));
        }
    }

    @LocalServerPort
    private int server;

    @Test
    void followsAnObjectionFromInstallationToTheAuthorsPrivatePage(@TempDir Path directory)
            throws IOException, InterruptedException {
        var root = Path.of(System.getProperty("basedir", "."), "../..").normalize();
        var command = new ProcessBuilder("node", "scripts/github-course.ts")
                .directory(root.toFile())
                .inheritIO();
        var env = command.environment();
        env.put("E2E_SERVER_URL", "http://localhost:" + server);
        env.put("GITHUB_RECORDING_PORT", Integer.toString(GITHUB));
        env.put("GITHUB_RECORDING_SECRET", SECRET);
        env.put("HEPHAESTUS_RUNTIME_PORT", Integer.toString(CALLBACK));
        env.put("HEPHAESTUS_RUNTIME_URL", LOCAL + RUNTIME);
        env.put("HEPHAESTUS_RUNTIME_TOKEN", TOKEN);
        env.put("HEPHAESTUS_E2E_RUNTIME_STATE", directory.toString());
        env.put("HEPHAESTUS_EVIDENCE_ENDPOINT", LOCAL + BUCKET);
        env.put("HEPHAESTUS_EVIDENCE_BUCKET", "evidence");
        var test = command.start();
        try {
            assertThat(test.waitFor(5, TimeUnit.MINUTES))
                    .as("The GitHub course finished")
                    .isTrue();
            assertThat(test.exitValue()).isZero();
        } finally {
            if (test.isAlive()) test.destroy();
        }
    }
}
