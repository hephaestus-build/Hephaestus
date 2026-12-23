package de.tum.cit.aet.hephaestus.connections.provider.slack.client;

import com.slack.api.Slack;
import com.slack.api.methods.SlackApiException;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.RateLimitSnapshot;
import de.tum.cit.aet.hephaestus.connections.provider.calls.ProviderReads;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackCalls;
import de.tum.cit.aet.hephaestus.connections.provider.slack.client.SlackTransport.Caller;
import de.tum.cit.aet.hephaestus.connections.provider.slack.client.SlackTransport.Use;
import de.tum.cit.aet.hephaestus.connections.provider.slack.credential.SlackGrants;
import de.tum.cit.aet.hephaestus.connections.provider.slack.credential.SlackTokenAnswers;
import de.tum.cit.aet.hephaestus.platform.errors.TransientFailure;
import de.tum.cit.aet.hephaestus.platform.provider.EgressExempt;
import de.tum.cit.aet.hephaestus.platform.provider.EgressExemption;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BooleanSupplier;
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
    public boolean isUsable(Grant grant) {
        return grants.token(grant).isPresent();
    }

    @Override
    public <T> T read(Grant grant, Call<T> call) throws SlackApiException, IOException {
        return repeated(left -> reported(grant, new Use.Read(), left, call));
    }

    @Override
    public <T> T readForRestore(Grant grant, Call<T> call) throws SlackApiException, IOException {
        return repeated(left -> under(
                new Caller(grant.teamId(), tokenOf(grants.tokenForRestore(grant)), _ -> {}),
                new Use.Read(),
                left,
                call));
    }

    @Override
    public <T> T send(Grant grant, Call<T> call) throws SlackApiException, IOException {
        return reported(grant, new Use.Write(), longest, call);
    }

    @Override
    public <T> T sendAdmitted(Grant grant, BooleanSupplier admit, Call<T> call) throws SlackApiException, IOException {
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

    /** A write that leaves once, with such a token, or with none for a sign-in. */
    public <T> T sendWith(@Nullable String token, Call<T> call) throws SlackApiException, IOException {
        return under(new Caller(null, token, _ -> {}), new Use.Write(), longest, call);
    }

    @FunctionalInterface
    private interface Attempt<T> {
        T within(Duration left) throws SlackApiException, IOException;
    }

    /** All attempts together end within the time of one call. Each one asks again for the token of its connection. */
    private <T> T repeated(Attempt<T> attempt) throws SlackApiException, IOException {
        try {
            return reads.read(longest, () -> {}, left -> {
                try {
                    return attempt.within(left);
                } catch (IOException broken) {
                    throw new UncheckedIOException(broken);
                } catch (SlackApiException refused) {
                    throw refused.getResponse().code() >= 500 ? new Outage(refused) : new Refused(refused);
                }
            });
        } catch (UncheckedIOException broken) {
            throw carriedBy(broken);
        } catch (Refused refused) {
            throw carriedBy(refused);
        }
    }

    /** The repeats throw no checked exception, so a wrapper carries it through them. The caller gets the original. */
    private static IOException carriedBy(UncheckedIOException wrapper) {
        return Objects.requireNonNull(wrapper.getCause());
    }

    private static SlackApiException carriedBy(Refused wrapper) {
        return wrapper.answer;
    }

    /** Carries an answer of Slack through the repeats. */
    private static class Refused extends RuntimeException {
        private static final long serialVersionUID = 1L;

        private final SlackApiException answer;

        Refused(SlackApiException answer) {
            super(answer);
            this.answer = answer;
        }
    }

    private static final class Outage extends Refused implements TransientFailure {
        private static final long serialVersionUID = 1L;

        Outage(SlackApiException answer) {
            super(answer);
        }
    }

    private <T> T reported(Grant grant, Use use, Duration left, Call<T> call) throws SlackApiException, IOException {
        String token = tokenOf(grants.token(grant));
        var caller = new Caller(grant.teamId(), token, answer -> answers.answered(grant.workspaceId(), token, answer));
        return under(caller, use, left, call);
    }

    private static String tokenOf(Optional<BearerToken> token) {
        return token.orElseThrow(NotConnected::new).token();
    }

    private <T> T under(Caller caller, Use use, Duration left, Call<T> call) throws SlackApiException, IOException {
        return call.on(SlackTransport.under(slack, limits, caller, use, left).methods());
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
