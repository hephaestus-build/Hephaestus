package de.tum.cit.aet.hephaestus.connections.provider.slack.client;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import com.slack.api.Slack;
import com.slack.api.SlackConfig;
import com.slack.api.util.http.SlackHttpClient;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackCalls;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackCalls.Grant;
import de.tum.cit.aet.hephaestus.connections.provider.slack.credential.SlackGrants;
import de.tum.cit.aet.hephaestus.connections.provider.slack.credential.SlackTokenAnswers;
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
        return new SlackClient(SlackTransport.create(config), grants, answers);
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
        return new SlackClient(Slack.getInstance(config, new SlackHttpClient(http)), grants, (_, _, _) -> {});
    }

    /** Closes calls that this class made. A mock has nothing to close. */
    public static void close(SlackCalls calls) {
        if (calls instanceof SlackClient client) client.close();
    }

    /** Each workspace is connected to T1, and a call reads the token that {@code token} gives then. */
    public static SlackGrants grants(Supplier<String> token) {
        var grants = mock(SlackGrants.class, withSettings().strictness(Strictness.LENIENT));
        when(grants.find(anyLong()))
                .thenAnswer(call -> Optional.of(new Grant(call.getArgument(0, Long.class), 42L, "T1", 1L)));
        when(grants.token(any())).thenAnswer(_ -> Optional.of(new BearerToken(token.get(), null)));
        return grants;
    }
}
