package de.tum.cit.aet.hephaestus.mentor.slack.messaging;

import com.slack.api.Slack;
import com.slack.api.SlackConfig;
import com.slack.api.util.http.SlackHttpClient;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackTokenAnswer;
import java.io.IOException;
import java.net.ProtocolException;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import okhttp3.Interceptor;
import okhttp3.MediaType;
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
 * Sends each Slack write once, and admits a post, an update or a delete after connection setup, just before OkHttp writes
 * the request.
 */
final class SlackSendFence implements Interceptor {

    /** The synchronous Slack SDK runs its network interceptor on the calling thread. */
    static final ThreadLocal<@Nullable Admission> ADMISSION = new ThreadLocal<>();

    private static final SlackSendFence INSTANCE = new SlackSendFence();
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

    private SlackSendFence() {}

    static Slack client(SlackConfig config) {
        var http = SlackHttpClient.buildOkHttpClient(config)
                .newBuilder()
                .addInterceptor(SlackSendFence::sendWriteOnce)
                .addNetworkInterceptor(INSTANCE)
                .build();
        return Slack.getInstance(config, new SlackHttpClient(http));
    }

    /**
     * A client for calls under one token, through the connections and the send fence of {@code slack}. It passes what each
     * answer says about the token to {@code answered}, on the calling thread.
     */
    static Slack reporting(Slack slack, Consumer<SlackTokenAnswer> answered) {
        SlackHttpClient shared = slack.getHttpClient();
        var http = shared.getOkHttpClient()
                .newBuilder()
                .addInterceptor(chain -> {
                    Response response = chain.proceed(chain.request());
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

    private static String method(Request request) {
        return request.url().pathSegments().getLast();
    }

    /** A Slack method that this client sends only under an admission for that method. */
    enum Write {
        POST("chat.postMessage"),
        DELETE("chat.delete"),
        UPDATE("chat.update");

        private final String method;

        Write(String method) {
            this.method = method;
        }

        private static @Nullable Write of(Request request) {
            String called = method(request);
            for (Write write : values()) if (write.method.equals(called)) return write;
            return null;
        }
    }

    static final class Admission {
        private final Write write;
        private final BooleanSupplier admit;
        private boolean asked;

        Admission(Write write, BooleanSupplier admit) {
            this.write = write;
            this.admit = admit;
        }

        Write write() {
            return write;
        }
    }

    static final class NotAdmitted extends ProtocolException {
        private static final long serialVersionUID = 1L;

        NotAdmitted() {
            super("The write was not admitted at its send boundary");
        }
    }

    @Override
    public Response intercept(Chain chain) throws IOException {
        var request = chain.request();
        Write write = Write.of(request);
        if (write == null) {
            return chain.proceed(request);
        }
        Admission admission = ADMISSION.get();
        if (admission == null || admission.write != write) throw new NotAdmitted();
        if (admission.asked) throw new ProtocolException("An admitted write is sent once");
        admission.asked = true;
        if (!admission.admit.getAsBoolean()) throw new NotAdmitted();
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
