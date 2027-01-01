package de.tum.cit.aet.hephaestus.context.integrations.slack.connections.client;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import com.slack.api.Slack;
import com.slack.api.SlackConfig;
import com.slack.api.util.http.SlackHttpClient;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageGrant;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.calls.ProviderLimits;
import de.tum.cit.aet.hephaestus.context.connections.integrations.calls.ProviderReadsFixture;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackCalls;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.credential.SlackGrants;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.credential.SlackTokenAnswers;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.util.Optional;
import java.util.function.Supplier;
import mockwebserver3.MockWebServer;
import okhttp3.EventListener;
import org.mockito.quality.Strictness;

/** The production client of Slack against an API that a test runs. */
public final class LocalSlack {
    private LocalSlack() {}

    public static SlackConfig configOf(String apiBase) {
        return SlackTransport.configOf(new SlackProperties(apiBase));
    }

    public static SlackCalls calls(MockWebServer api, SlackGrants grants) {
        return calls(configOf(api.url("/").toString()), grants, (_, _, _) -> {});
    }

    public static SlackCalls calls(SlackConfig config, SlackGrants grants, SlackTokenAnswers answers) {
        return calls(config, grants, answers, Clock.systemUTC());
    }

    /** @param clock the time in which the calls wait for a limit */
    public static SlackCalls calls(SlackConfig config, SlackGrants grants, SlackTokenAnswers answers, Clock clock) {
        return client(SlackTransport.create(config), grants, answers, new SimpleMeterRegistry(), clock);
    }

    /** The same client, whose connections tell {@code listener} what they do. */
    public static SlackCalls calls(MockWebServer api, SlackGrants grants, EventListener listener) {
        var config = configOf(api.url("/").toString());
        var http = SlackTransport.create(config)
                .getHttpClient()
                .getOkHttpClient()
                .newBuilder()
                .eventListener(listener)
                .build();
        return client(
                Slack.getInstance(config, new SlackHttpClient(http)),
                grants,
                (_, _, _) -> {},
                new SimpleMeterRegistry(),
                Clock.systemUTC());
    }

    /** A client for calls whose token no connection stores. */
    public static SlackClient client(MockWebServer api) {
        return client(
                SlackTransport.create(configOf(api.url("/").toString())),
                mock(SlackGrants.class),
                (_, _, _) -> {},
                new SimpleMeterRegistry(),
                Clock.systemUTC());
    }

    static SlackClient client(
            Slack slack, SlackGrants grants, SlackTokenAnswers answers, MeterRegistry meters, Clock clock) {
        var limits = new SlackLimits(new ProviderLimits(clock), meters, clock);
        return new SlackClient(slack, grants, answers, limits, ProviderReadsFixture.withoutWaits());
    }

    /** Closes calls that this class made. A mock has nothing to close. */
    public static void close(SlackCalls calls) {
        if (calls instanceof SlackClient client) client.close();
    }

    /** Each workspace is connected to T1, and a call reads the token that {@code token} gives then. */
    public static SlackGrants grants(Supplier<String> token) {
        var grants = mock(SlackGrants.class, withSettings().strictness(Strictness.LENIENT));
        when(grants.find(anyLong()))
                .thenAnswer(call -> Optional.of(new MessageGrant(
                        call.getArgument(0, Long.class), 42L, "T1", 1L, ConnectionPurpose.WORK, null)));
        when(grants.find(anyLong(), any()))
                .thenAnswer(call -> Optional.of(new MessageGrant(
                        call.getArgument(0, Long.class),
                        42L,
                        "T1",
                        1L,
                        call.getArgument(1, ConnectionPurpose.class),
                        null)));
        when(grants.token(any())).thenAnswer(_ -> new BearerToken(token.get(), null));
        return grants;
    }
}
