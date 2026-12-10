package de.tum.cit.aet.hephaestus.integration.slack.messaging;

import com.slack.api.Slack;
import com.slack.api.SlackConfig;
import com.slack.api.util.http.SlackHttpClient;
import java.io.IOException;
import java.net.ProtocolException;
import java.util.function.BooleanSupplier;
import okhttp3.Interceptor;
import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okio.BufferedSink;
import org.jspecify.annotations.Nullable;

/** Admits a Slack post or delete after connection setup, just before OkHttp writes the request. */
final class SlackSendFence implements Interceptor {

    /** The synchronous Slack SDK runs its network interceptor on the calling thread. */
    static final ThreadLocal<@Nullable Admission> ADMISSION = new ThreadLocal<>();

    private static final SlackSendFence INSTANCE = new SlackSendFence();

    private SlackSendFence() {}

    static Slack client(SlackConfig config) {
        var http = SlackHttpClient.buildOkHttpClient(config)
                .newBuilder()
                .addInterceptor(SlackSendFence::sendFencedOnce)
                .addNetworkInterceptor(INSTANCE)
                .build();
        return Slack.getInstance(config, new SlackHttpClient(http));
    }

    private static Response sendFencedOnce(Interceptor.Chain chain) throws IOException {
        var request = chain.request();
        var body = request.body();
        if (body == null || Write.of(request) == null) {
            return chain.proceed(request);
        }
        // The SDK disables redirects. A one-shot body also stops HTTP follow-ups such as 503 with Retry-After: 0.
        // Only a fresh outbox attempt can authorize sending the form again.
        return chain.withRetryOnConnectionFailure(false)
                .proceed(request.newBuilder().post(oneShot(body)).build());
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
            String called = request.url().pathSegments().getLast();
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
