package de.tum.cit.aet.hephaestus.platform.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.LinkedBlockingQueue;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;

@Tag("unit")
class RuntimeClientTest {
    @Test
    void refusesToStartReviewsWithoutAnEvidenceBucket() {
        assertThatThrownBy(() -> new RuntimeClient(RestClient.builder(), "http://runtime.test", "t".repeat(32), " "))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Set hephaestus.evidence.bucket before you start a server that runs Reviews.");
    }

    @Test
    void shouldSendTheDeclarationsAndReturnTheCompilerLine() throws Exception {
        var json = JsonMapper.builder().build();
        var requests = new LinkedBlockingQueue<String>();
        var declarations = json.readTree("""
                {"inputs":["work"],"roles":["judge"],"kinds":["note"],"partTypes":["text"],"relations":["mentions"]}
                """);
        var diagnostic = "workflow.ts:3: Unknown name \"title\". Choose from text.";
        var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            requests.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            var answer = json.writeValueAsBytes(
                    json.createObjectNode().put("ok", false).put("diagnostic", diagnostic));
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, answer.length);
            try (var body = exchange.getResponseBody()) {
                body.write(answer);
            }
        });
        server.start();
        try {
            var url = "http://127.0.0.1:" + server.getAddress().getPort();
            var client = new RuntimeClient(RestClient.builder(), url, "t".repeat(32), "evidence");
            assertThatThrownBy(() -> client.compile(11, 7, "default", "source", null, declarations))
                    .isInstanceOf(InvalidInputException.class)
                    .hasMessage(diagnostic);
            assertThat(json.readTree(requests.remove()).at("/body/declarations"))
                    .isEqualTo(declarations);
        } finally {
            server.stop(0);
        }
    }

    /** The audience follows the authenticated session address. */
    @ParameterizedTest
    @CsvSource({
        "session:personal:11/7, PERSONAL",
        "session:shared:5, OPERATIONAL",
        "session:shared:personal:5, OPERATIONAL"
    })
    void shouldCallAsPersonalOnlyForAPersonalSession(String owner, String audience) throws Exception {
        var audiences = new LinkedBlockingQueue<String>();
        var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            audiences.add(exchange.getRequestHeaders().getFirst("X-Runtime-Audience"));
            byte[] answer = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, answer.length);
            try (var body = exchange.getResponseBody()) {
                body.write(answer);
            }
        });
        server.start();
        try {
            var url = "http://127.0.0.1:" + server.getAddress().getPort();
            var client = new RuntimeClient(RestClient.builder(), url, "t".repeat(32), "evidence");
            client.post("event", 11, owner, "system", "key", JsonNodeFactory.instance.objectNode());
        } finally {
            server.stop(0);
        }
        assertThat(audiences).containsExactly(audience);
    }
}
