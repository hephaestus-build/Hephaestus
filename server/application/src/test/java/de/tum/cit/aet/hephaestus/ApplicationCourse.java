package de.tum.cit.aet.hephaestus;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventConsumer;
import de.tum.cit.aet.hephaestus.platform.telemetry.logging.LogCapture;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import jakarta.servlet.Filter;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.springframework.boot.restclient.RestClientCustomizer;
import org.springframework.boot.restclient.RestTemplateCustomizer;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.webclient.WebClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ExchangeFunctions;

/** A real application database, runtime and callbacks with selected upstream hosts recorded locally. */
final class ApplicationCourse {
    private static final String LOCAL = "http://127.0.0.1:";

    private static final String BUCKET = "evidence";
    private static final String TOKEN = "course-runtime-credential-for-an-isolated-test";
    /** The key of the provider that each course saves: {@code runtime/test/provider.ts}. */
    private static final String MODEL_KEY = "planted-provider-key-5d1c0f";

    private final CourseTrace trace = new CourseTrace();
    private PostgreSQLTestContainer.@Nullable TestDatabase courseDatabase;
    private final String name;
    private final Set<String> hosts;
    private final int recording = port();
    private final int callback = port();
    private final int runtime = port();
    private final int bucket = port();

    ApplicationCourse(String name, Set<String> hosts) {
        this.name = name;
        this.hosts = hosts;
    }

    private static int port() {
        try (var socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        } catch (IOException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    String recordingUrl() {
        return LOCAL + recording;
    }

    JdbcTemplate database() {
        return PostgreSQLTestContainer.ownerJdbc(Objects.requireNonNull(courseDatabase));
    }

    void configure(DynamicPropertyRegistry registry) {
        var database = PostgreSQLTestContainer.createApplicationDatabase(name + "_course");
        courseDatabase = database;
        registry.add("spring.liquibase.enabled", () -> false);
        registry.add("spring.datasource.url", database::jdbcUrl);
        registry.add("spring.datasource.username", database::username);
        registry.add("spring.datasource.password", database::password);
        registry.add("hephaestus.runtime.token", () -> TOKEN);
        registry.add("hephaestus.runtime.url", () -> LOCAL + runtime);
        registry.add("hephaestus.runtime.port", () -> callback);
        // Test properties do not get the environment variable aliases that Spring gives system variables.
        registry.add("hephaestus.evidence.bucket", () -> BUCKET);
        registry.add("HEPHAESTUS_EVIDENCE_BUCKET", () -> BUCKET);
        registry.add("HEPHAESTUS_EVIDENCE_REGION", () -> "us-east-1");
        registry.add("HEPHAESTUS_EVIDENCE_ACCESS_KEY", () -> "stand-in");
        registry.add("HEPHAESTUS_EVIDENCE_SECRET_KEY", () -> "stand-in");
        registry.add("HEPHAESTUS_EVIDENCE_ENDPOINT", () -> LOCAL + bucket);
    }

    abstract static class Recording {
        private final ApplicationCourse course;

        Recording(ApplicationCourse course) {
            this.course = course;
        }

        @Bean
        FilterRegistrationBean<Filter> courseCallbacks() {
            return course.trace.callbacks();
        }

        private URI endpoint(URI uri) {
            if (!course.hosts.contains(uri.getHost())) return uri;
            return URI.create(course.recordingUrl()
                    + uri.getRawPath()
                    + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery()));
        }

        private final ClientHttpRequestInterceptor http = (request, body, next) -> {
            var url = endpoint(request.getURI());
            if (url.equals(request.getURI())) return next.execute(request, body);
            var replay = new SimpleClientHttpRequestFactory().createRequest(url, request.getMethod());
            replay.getHeaders().putAll(request.getHeaders());
            if (body.length > 0) replay.getBody().write(body);
            return replay.execute();
        };

        @Bean
        RestClientCustomizer recordedToken() {
            return builder -> builder.requestInterceptor(http);
        }

        @Bean
        @SuppressWarnings("removal")
        RestTemplateCustomizer recordedProfile() {
            return template -> template.getInterceptors().add(http);
        }

        @Bean
        WebClientCustomizer recordedNetwork() {
            // The production connector rejects loopback. Only the recorded hosts use this test exchange.
            var replay = ExchangeFunctions.create(new ReactorClientHttpConnector());
            return builder -> builder.filter((request, next) -> {
                var target = endpoint(request.url());
                if (target.equals(request.url())) return next.exchange(request);
                return replay.exchange(ClientRequest.from(request).url(target).build());
            });
        }
    }

    void assertCourseCompletes(int server, Path directory, Map<String, String> extra)
            throws IOException, InterruptedException {
        var root = Path.of(System.getProperty("basedir", "."), "../..").normalize();
        var command = new ProcessBuilder("node", "scripts/" + name + "-course.ts")
                .directory(root.toFile())
                .inheritIO();
        var env = command.environment();
        env.put("E2E_SERVER_URL", "http://localhost:" + server);
        env.put(name.toUpperCase(Locale.ROOT) + "_RECORDING_PORT", Integer.toString(recording));
        env.putAll(extra);
        env.put("HEPHAESTUS_RUNTIME_PORT", Integer.toString(callback));
        env.put("HEPHAESTUS_RUNTIME_URL", LOCAL + runtime);
        env.put("HEPHAESTUS_RUNTIME_TOKEN", TOKEN);
        env.put("HEPHAESTUS_E2E_RUNTIME_STATE", directory.toString());
        env.put("HEPHAESTUS_EVIDENCE_ENDPOINT", LOCAL + bucket);
        env.put("HEPHAESTUS_EVIDENCE_BUCKET", BUCKET);
        try (var events = new LogCapture(ProviderEventConsumer.class);
                var logs = new LogCapture(Logger.ROOT_LOGGER_NAME)) {
            var test = command.start();
            try {
                assertThat(test.waitFor(5, TimeUnit.MINUTES))
                        .as("The %s course finished", name)
                        .isTrue();
                assertThat(events.events("integration.event.attempt_failed"))
                        .as("Provider event handlers must succeed without a failed attempt in the %s course", name)
                        .isEmpty();
                assertThat(test.exitValue()).isZero();
                // The runtime of the course searches its own stores and output for the key.
                assertThat(tablesWith(MODEL_KEY))
                        .as("Tables with the key of a provider")
                        .isEmpty();
                assertThat(logs.encoded().stream().filter(line -> line.contains(MODEL_KEY)))
                        .as("Log records with the key of a provider")
                        .isEmpty();
            } finally {
                if (test.isAlive()) {
                    test.destroy();
                    if (!test.waitFor(5, TimeUnit.SECONDS)) test.destroyForcibly();
                }
            }
        } catch (IOException | InterruptedException | AssertionError | RuntimeException failure) {
            try {
                trace.save(root, name, directory, database());
            } catch (IOException | InterruptedException | RuntimeException diagnostic) {
                failure.addSuppressed(diagnostic);
            }
            throw failure;
        }
    }

    /** Every table of the application that holds this text: shared records, traces, exports and saved Cases. */
    List<String> tablesWith(String words) {
        var jdbc = database();
        return jdbc
                .queryForList(
                        "SELECT quote_ident(schemaname) || '.' || quote_ident(tablename) FROM pg_tables"
                                + " WHERE schemaname NOT IN ('pg_catalog', 'information_schema') ORDER BY 1",
                        String.class)
                .stream()
                .filter(table -> Boolean.TRUE.equals(jdbc.queryForObject(
                        "SELECT EXISTS (SELECT FROM " + table + " one WHERE strpos(one::text, ?) > 0)",
                        Boolean.class,
                        words)))
                .map(table -> table.replaceFirst("^public\\.", ""))
                .toList();
    }
}
