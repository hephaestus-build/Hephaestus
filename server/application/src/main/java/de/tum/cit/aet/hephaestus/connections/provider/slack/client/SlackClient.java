package de.tum.cit.aet.hephaestus.connections.provider.slack.client;

import com.slack.api.Slack;
import com.slack.api.methods.SlackApiException;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackCalls;
import de.tum.cit.aet.hephaestus.connections.provider.slack.client.SlackTransport.Use;
import de.tum.cit.aet.hephaestus.connections.provider.slack.credential.SlackGrants;
import de.tum.cit.aet.hephaestus.connections.provider.slack.credential.SlackTokenAnswer;
import de.tum.cit.aet.hephaestus.connections.provider.slack.credential.SlackTokenAnswers;
import de.tum.cit.aet.hephaestus.platform.provider.EgressExempt;
import de.tum.cit.aet.hephaestus.platform.provider.EgressExemption;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Reads the token of the grant for each call, and tells the connection what Slack says about it. */
@Component
@EgressExempt(EgressExemption.TRANSPORT)
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
class SlackClient implements SlackCalls, AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(SlackClient.class);

    private final Slack slack;
    private final SlackGrants grants;
    private final SlackTokenAnswers answers;

    @Autowired
    SlackClient(SlackProperties properties, SlackGrants grants, SlackTokenAnswers answers) {
        this(SlackTransport.create(properties), grants, answers);
    }

    SlackClient(Slack slack, SlackGrants grants, SlackTokenAnswers answers) {
        this.slack = slack;
        this.grants = grants;
        this.answers = answers;
    }

    @Override
    public boolean isUsable(Grant grant) {
        return grants.token(grant).isPresent();
    }

    @Override
    public <T> T read(Grant grant, Call<T> call) throws SlackApiException, IOException {
        return reported(grant, new Use.Read(), call);
    }

    @Override
    public <T> T readForRestore(Grant grant, Call<T> call) throws SlackApiException, IOException {
        return under(grants.tokenForRestore(grant), new Use.Read(), _ -> {}, call);
    }

    @Override
    public <T> T send(Grant grant, Call<T> call) throws SlackApiException, IOException {
        return reported(grant, new Use.Write(), call);
    }

    @Override
    public <T> T sendAdmitted(Grant grant, BooleanSupplier admit, Call<T> call) throws SlackApiException, IOException {
        return reported(grant, new Use.AdmittedWrite(admit), call);
    }

    private <T> T reported(Grant grant, Use use, Call<T> call) throws SlackApiException, IOException {
        var token = grants.token(grant);
        return under(
                token,
                use,
                answer -> token.ifPresent(used -> answers.answered(grant.workspaceId(), used.token(), answer)),
                call);
    }

    private <T> T under(Optional<BearerToken> token, Use use, Consumer<SlackTokenAnswer> answered, Call<T> call)
            throws SlackApiException, IOException {
        String used = token.orElseThrow(NotConnected::new).token();
        return call.on(SlackTransport.under(slack, used, use, answered).methods());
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
