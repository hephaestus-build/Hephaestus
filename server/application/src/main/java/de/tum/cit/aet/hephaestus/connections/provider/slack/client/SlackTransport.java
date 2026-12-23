package de.tum.cit.aet.hephaestus.connections.provider.slack.client;

import com.slack.api.Slack;
import com.slack.api.SlackConfig;
import com.slack.api.util.http.SlackHttpClient;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackCalls;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackCalls.NotAdmitted;
import de.tum.cit.aet.hephaestus.connections.provider.slack.credential.SlackTokenAnswer;
import de.tum.cit.aet.hephaestus.platform.provider.EgressExempt;
import de.tum.cit.aet.hephaestus.platform.provider.EgressExemption;
import java.io.IOException;
import java.net.ProtocolException;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import okhttp3.FormBody;
import okhttp3.Headers;
import okhttp3.Interceptor;
import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.MultipartBody.Part;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okio.BufferedSink;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.json.JsonMapper;

/**
 * The one HTTP client of the Slack Web API. It sends each write once, admits a post, an update or a delete after
 * connection setup, just before OkHttp writes the request, and puts the token on a call that its caller made without one.
 */
@EgressExempt(EgressExemption.TRANSPORT)
final class SlackTransport {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final long ENVELOPE_BYTES = 8 * 1024;

    /** The methods that only read. OkHttp may send only these again after a broken connection. */
    private static final Set<String> READS = Set.of(
            "auth.test",
            "conversations.history",
            "conversations.info",
            "conversations.list",
            "conversations.members",
            "conversations.replies",
            "users.conversations",
            "users.info");

    /** The methods that leave only under an admission. */
    private static final Set<String> ADMITTED = Set.of("chat.postMessage", "chat.update", "chat.delete");

    private SlackTransport() {}

    /** The SDK's shared default client and its configuration stay unchanged. */
    static Slack create(SlackProperties properties) {
        return create(configOf(properties));
    }

    static SlackConfig configOf(SlackProperties properties) {
        SlackConfig config = new SlackConfig();
        config.setHttpClientCallTimeoutMillis(Math.toIntExact(SlackCalls.LONGEST_CALL.toMillis()));
        config.setMethodsEndpointUrlPrefix(properties.apiBase() + "/api/");
        // SDK statistics can issue auth.test before a method call. An admitted post must make only its own request.
        config.getMethodsConfig().setStatsEnabled(false);
        return config;
    }

    static Slack create(SlackConfig config) {
        var http = SlackHttpClient.buildOkHttpClient(config)
                .newBuilder()
                .addInterceptor(SlackTransport::sendWriteOnce)
                .addNetworkInterceptor(SlackTransport::admit)
                .build();
        return Slack.getInstance(config, new SlackHttpClient(http));
    }

    /**
     * A client for one call under {@code token}, through the connections and the interceptors of {@code slack}. It passes
     * what the answer says about the token to {@code answered}, on the calling thread.
     */
    static Slack under(Slack slack, String token, Use use, Consumer<SlackTokenAnswer> answered) {
        SlackHttpClient shared = slack.getHttpClient();
        var http = shared.getOkHttpClient()
                .newBuilder()
                .addInterceptor(chain -> {
                    var request = chain.request();
                    if (use instanceof Use.Read && !READS.contains(method(request))) {
                        throw new ProtocolException(method(request) + " is no known read");
                    }
                    if (namesToken(request)) throw new IllegalArgumentException("A call names no token of its own");
                    Response response = chain.proceed(request.newBuilder()
                            .header("Authorization", "Bearer " + token)
                            .tag(Use.class, use)
                            .build());
                    try {
                        answered.accept(tokenAnswer(response));
                    } catch (IOException | RuntimeException e) {
                        response.close();
                        throw e;
                    }
                    return response;
                })
                .build();
        return Slack.getInstance(slack.getConfig(), new SlackHttpClient(http));
    }

    /** What the caller said that it does with its call. */
    sealed interface Use {
        record Read() implements Use {}

        record Write() implements Use {}

        /** One write, admitted at most once. */
        final class AdmittedWrite implements Use {
            private final BooleanSupplier admit;
            private boolean asked;

            AdmittedWrite(BooleanSupplier admit) {
                this.admit = admit;
            }
        }
    }

    /** Slack answers a refused token with status 200 and {@code {"ok":false,"error":"…"}}. */
    private static SlackTokenAnswer tokenAnswer(Response response) throws IOException {
        // An answer with an error is short. A long page is cut here, but its "ok" comes before its content.
        try (JsonParser json =
                JSON.createParser(response.peekBody(ENVELOPE_BYTES).byteStream())) {
            if (json.nextToken() != JsonToken.START_OBJECT) return SlackTokenAnswer.OTHER;
            while (json.nextToken() == JsonToken.PROPERTY_NAME) {
                String field = json.currentName();
                JsonToken value = json.nextToken();
                if ("ok".equals(field) && value == JsonToken.VALUE_TRUE) return SlackTokenAnswer.of(null);
                if ("error".equals(field) && value == JsonToken.VALUE_STRING) {
                    return SlackTokenAnswer.of(json.getString());
                }
                json.skipChildren();
            }
            return SlackTokenAnswer.OTHER;
        } catch (JacksonException notAnEnvelope) {
            return SlackTokenAnswer.OTHER;
        }
    }

    private static Response sendWriteOnce(Interceptor.Chain chain) throws IOException {
        var request = chain.request();
        var body = request.body();
        if (body == null || READS.contains(method(request))) {
            return chain.proceed(request);
        }
        // The SDK disables redirects. A one-shot body also stops HTTP follow-ups such as 503 with Retry-After: 0.
        // Slack may have done the write already, so only its caller can decide to send it again.
        return chain.withRetryOnConnectionFailure(false)
                .proceed(request.newBuilder().post(oneShot(body)).build());
    }

    /** Slack reads a token from the header, the form or the address. The SDK writes "Bearer null" for a call without one. */
    private static boolean namesToken(Request request) {
        String header = request.header("Authorization");
        if (header != null && !header.equals("Bearer null")) return true;
        if (request.url().queryParameterNames().contains("token")) return true;
        return switch (request.body()) {
            case FormBody form ->
                IntStream.range(0, form.size()).anyMatch(i -> form.name(i).equals("token"));
            case MultipartBody parts -> parts.parts().stream().anyMatch(SlackTransport::isToken);
            case null, default -> false;
        };
    }

    private static boolean isToken(Part part) {
        Headers headers = part.headers();
        String disposition = headers == null ? null : headers.get("Content-Disposition");
        return disposition != null && disposition.contains("name=\"token\"");
    }

    private static String method(Request request) {
        return request.url().pathSegments().getLast();
    }

    private static Response admit(Interceptor.Chain chain) throws IOException {
        var request = chain.request();
        if (request.tag(Use.class) instanceof Use.AdmittedWrite write) {
            if (write.asked) throw new ProtocolException("An admitted write is sent once");
            write.asked = true;
            if (!write.admit.getAsBoolean()) throw new NotAdmitted();
        } else if (ADMITTED.contains(method(request))) {
            throw new NotAdmitted();
        }
        return chain.proceed(request);
    }

    private static RequestBody oneShot(RequestBody body) {
        return new RequestBody() {
            @Override
            public @Nullable MediaType contentType() {
                return body.contentType();
            }

            @Override
            public long contentLength() throws IOException {
                return body.contentLength();
            }

            @Override
            public boolean isOneShot() {
                return true;
            }

            @Override
            public void writeTo(BufferedSink sink) throws IOException {
                body.writeTo(sink);
            }
        };
    }
}
