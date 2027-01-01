package de.tum.cit.aet.hephaestus.connections.integrations.slack.client;

import com.slack.api.Slack;
import com.slack.api.methods.SlackApiException;
import com.slack.api.model.File;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageGrant;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.contract.RateLimitSnapshot;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.connections.integrations.calls.ProviderReads;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.SlackCalls;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.client.SlackTransport.Caller;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.client.SlackTransport.Use;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.credential.SlackGrants;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.credential.SlackTokenAnswers;
import de.tum.cit.aet.hephaestus.platform.provider.EgressExempt;
import de.tum.cit.aet.hephaestus.platform.provider.EgressExemption;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import okhttp3.Request;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Reads the token of the grant for each attempt, and tells the connection what Slack says about it. */
@Component
@EgressExempt(EgressExemption.TRANSPORT)
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
public class SlackClient implements SlackCalls, AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(SlackClient.class);

    private final Slack slack;
    private final SlackGrants grants;
    private final SlackTokenAnswers answers;
    private final SlackLimits limits;
    private final ProviderReads reads;
    private final Duration longest;

    @Autowired
    SlackClient(
            SlackProperties properties,
            SlackGrants grants,
            SlackTokenAnswers answers,
            SlackLimits limits,
            ProviderReads reads) {
        this(SlackTransport.create(properties), grants, answers, limits, reads);
    }

    SlackClient(Slack slack, SlackGrants grants, SlackTokenAnswers answers, SlackLimits limits, ProviderReads reads) {
        this.slack = slack;
        this.grants = grants;
        this.answers = answers;
        this.limits = limits;
        this.reads = reads;
        this.longest = Duration.ofMillis(slack.getHttpClient().getOkHttpClient().callTimeoutMillis());
    }

    @Override
    public boolean isUsable(MessageGrant grant) {
        try {
            grants.token(grant);
            return true;
        } catch (ConnectionEndedException ended) {
            return false;
        }
    }

    @Override
    public <T> T read(MessageGrant grant, Call<T> call) throws SlackApiException, IOException {
        return repeated(left -> reported(grant, new Use.Read(), left, call));
    }

    @Override
    public <T> T send(MessageGrant grant, Call<T> call) throws SlackApiException, IOException {
        return reported(grant, new Use.Write(), longest, call);
    }

    @Override
    public <T> T sendAdmitted(MessageGrant grant, BooleanSupplier admit, Call<T> call)
            throws SlackApiException, IOException {
        return reported(grant, new Use.AdmittedWrite(admit), longest, call);
    }

    @Override
    public Optional<RateLimitSnapshot> latestLimit(String teamId) {
        return limits.latest(teamId);
    }

    /**
     * A read with a token that no active connection names. No connection hears what Slack says about it.
     *
     * @param team null if the call finds it out
     */
    public <T> T readWith(@Nullable String team, String token, Call<T> call) throws SlackApiException, IOException {
        return repeated(left -> under(new Caller(team, token, _ -> {}), new Use.Read(), left, call));
    }

    /**
     * A write that leaves once, with such a token.
     *
     * @param team null for a sign-in, which finds it out
     * @param token null for a sign-in, which has none
     */
    public <T> T sendWith(@Nullable String team, @Nullable String token, Call<T> call)
            throws SlackApiException, IOException {
        return under(new Caller(team, token, _ -> {}), new Use.Write(), longest, call);
    }

    @FunctionalInterface
    private interface Attempt<T> {
        T within(Duration left) throws SlackApiException, IOException;
    }

    /** What Slack answered: the value, or the refusal that no repeat changes. */
    @FunctionalInterface
    private interface Answer<T> {
        T get() throws SlackApiException;
    }

    /** All attempts together end within the time of one call. Each one asks again for the token of its connection. */
    private <T> T repeated(Attempt<T> attempt) throws SlackApiException, IOException {
        Answer<T> answer;
        try {
            answer = reads.read("Slack", longest, () -> {}, left -> answerOf(attempt, left));
        } catch (UncheckedIOException last) {
            throw original(last);
        }
        return answer.get();
    }

    /** The caller gets the failure of the last attempt, not the wrapper that the repeats need. */
    private static IOException original(UncheckedIOException last) throws SlackApiException {
        IOException broken = Objects.requireNonNull(last.getCause());
        if (broken.getCause() instanceof SlackApiException outage) throw outage;
        return broken;
    }

    /** The repeats take no checked exception, and an outage repeats like a broken connection. */
    private static <T> Answer<T> answerOf(Attempt<T> attempt, Duration left) {
        try {
            T value = attempt.within(left);
            return () -> value;
        } catch (SlackApiException refused) {
            if (refused.getResponse().code() >= 500) throw new UncheckedIOException(new IOException(refused));
            return () -> {
                throw refused;
            };
        } catch (IOException broken) {
            throw new UncheckedIOException(broken);
        }
    }

    private <T> T reported(MessageGrant grant, Use use, Duration left, Call<T> call)
            throws SlackApiException, IOException {
        String token = grants.token(grant).token();
        boolean recorded = grant.purpose().recordsReadability();
        var caller = new Caller(grant.teamId(), token, answer -> {
            if (recorded) answers.answered(grant.workspaceId(), token, answer);
        });
        return under(caller, use, left, call);
    }

    private <T> T under(Caller caller, Use use, Duration left, Call<T> call) throws SlackApiException, IOException {
        return call.on(SlackTransport.under(slack, limits, caller, use, left).methods());
    }

    @Override
    public ItemParts.ImageRead image(MessageGrant grant, File file) {
        if (file.getSize() == null
                || file.getSize() <= 0
                || file.getUrlPrivate() == null
                || file.isExternal()
                || !"hosted".equals(file.getMode())
                || !grant.teamId().equals(file.getUserTeam())) return Gap.REFUSED;
        if (file.getSize() > ItemParts.MAX_IMAGE_BYTES) return Gap.TOO_LARGE;
        var http = slack.getHttpClient()
                .getOkHttpClient()
                .newBuilder()
                .followRedirects(false)
                .followSslRedirects(false)
                .callTimeout(longest)
                .build();
        try {
            var uri = URI.create(file.getUrlPrivate());
            for (int hop = 0; hop <= 2; hop++) {
                if (!fileOrigin(uri)) return Gap.REFUSED;
                var request = new Request.Builder()
                        .url(uri.toASCIIString())
                        .header("Authorization", "Bearer " + grants.token(grant).token())
                        .build();
                try (var response = http.newCall(request).execute()) {
                    if (response.isRedirect()) {
                        var location = response.header("Location");
                        if (location == null) return Gap.UNAVAILABLE;
                        uri = uri.resolve(location);
                        continue;
                    }
                    var body = response.body();
                    if (!response.isSuccessful() || body == null) return Gap.UNAVAILABLE;
                    if (body.contentLength() > ItemParts.MAX_IMAGE_BYTES) return Gap.TOO_LARGE;
                    var bytes = body.byteStream().readNBytes(ItemParts.MAX_IMAGE_BYTES + 1);
                    if (bytes.length > ItemParts.MAX_IMAGE_BYTES) return Gap.TOO_LARGE;
                    if (bytes.length != file.getSize()) return Gap.UNAVAILABLE;
                    return imageBytes(file.getFiletype(), bytes);
                }
            }
        } catch (IllegalArgumentException | IOException ignored) {
            // A provider error can contain the signed file address.
            return Gap.UNAVAILABLE;
        }
        return Gap.REFUSED;
    }

    static boolean fileOrigin(URI uri) {
        return "https".equals(uri.getScheme())
                && "files.slack.com".equals(uri.getHost())
                && uri.getPort() == -1
                && uri.getRawUserInfo() == null
                && uri.getFragment() == null;
    }

    static ItemParts.ImageRead imageBytes(String type, byte[] bytes) {
        if (bytes.length > ItemParts.MAX_IMAGE_BYTES) return Gap.TOO_LARGE;
        boolean png = "png".equals(type)
                && bytes.length >= 8
                && ByteBuffer.wrap(bytes).getLong() == 0x89504e470d0a1a0aL;
        boolean jpeg = ("jpg".equals(type) || "jpeg".equals(type))
                && bytes.length >= 3
                && bytes[0] == (byte) 0xff
                && bytes[1] == (byte) 0xd8
                && bytes[2] == (byte) 0xff;
        return png || jpeg ? new ItemParts.Image(bytes) : Gap.UNSUPPORTED;
    }

    /** Closes the HTTP client and the executors of its configuration. */
    @PreDestroy
    @Override
    public void close() {
        try {
            slack.close();
        } catch (Exception e) {
            log.warn("Slack client did not close: {}", e.getClass().getSimpleName());
        }
    }
}
