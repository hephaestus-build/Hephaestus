package de.tum.cit.aet.hephaestus.mentor.composer;

import de.tum.cit.aet.hephaestus.testconfig.LiveLlmCredentials;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

final class LiveChatTransport {
    private static final JsonMapper MAPPER = new JsonMapper();
    private final HttpClient client =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(30)).build();
    private final LiveLlmCredentials creds;
    private final Set<String> servedModels = new HashSet<>();
    private int requests;

    LiveChatTransport(LiveLlmCredentials creds) {
        this.creds = creds;
    }

    /**
     * The model names the endpoint reported serving since the last {@link #startCase}, which can differ from
     * the one requested.
     */
    Set<String> servedModels() {
        return Set.copyOf(servedModels);
    }

    /**
     * Starts a new measurement, so that one case reports only the models that served its own calls and the requests it
     * sent.
     */
    void startCase() {
        servedModels.clear();
        requests = 0;
    }

    /** The HTTP requests sent since the last {@link #startCase}: one for each model call, never a second one. */
    int requests() {
        return requests;
    }

    ChatResponse call(byte[] body) {
        requests++;
        return send(creds.chatCompletions(), body);
    }

    private ChatResponse send(URI url, byte[] body) {
        var request = HttpRequest.newBuilder(url)
                .timeout(Duration.ofMinutes(10))
                .header("authorization", "Bearer " + creds.apiKey())
                .header("content-type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                .build();
        try {
            var response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() != 200) {
                return new ChatResponse(response.statusCode(), response.body());
            }
            if (!isEventStream(response)) {
                noteServedModel(MAPPER.readTree(response.body()));
                return new ChatResponse(200, response.body());
            }
            return new ChatResponse(503, new byte[0]);
        } catch (IOException failed) {
            return new ChatResponse(503, new byte[0]);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return new ChatResponse(503, new byte[0]);
        }
    }

    private static boolean isEventStream(HttpResponse<byte[]> response) {
        return response.headers()
                .firstValue("content-type")
                .map(type -> type.toLowerCase(Locale.ROOT).startsWith("text/event-stream"))
                .orElse(false);
    }

    private void noteServedModel(JsonNode answer) {
        String served = answer.path("model").asString("");
        if (!served.isBlank()) servedModels.add(served);
    }

    @SuppressWarnings("ArrayRecordComponent")
    record ChatResponse(int status, byte[] body) {}
}
