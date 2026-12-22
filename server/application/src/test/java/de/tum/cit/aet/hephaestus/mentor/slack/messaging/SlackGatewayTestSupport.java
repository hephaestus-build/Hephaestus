package de.tum.cit.aet.hephaestus.mentor.slack.messaging;

import com.slack.api.Slack;
import com.slack.api.util.http.SlackHttpClient;
import de.tum.cit.aet.hephaestus.connections.provider.slack.client.SlackProperties;
import de.tum.cit.aet.hephaestus.connections.provider.slack.credential.SlackCredentialProvider;
import de.tum.cit.aet.hephaestus.delivery.egress.EgressGuards;
import de.tum.cit.aet.hephaestus.mentor.slack.metrics.SlackMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import okhttp3.EventListener;

public final class SlackGatewayTestSupport {
    private SlackGatewayTestSupport() {}

    public static SlackMessageService withConnectionListener(
            SlackProperties properties, SlackCredentialProvider credentials, EventListener listener) {
        var config = SlackMessageService.nativeConfig(properties);
        var client = SlackSendFence.client(config);
        var http = client.getHttpClient()
                .getOkHttpClient()
                .newBuilder()
                .eventListener(listener)
                .build();
        var metrics = new SimpleMeterRegistry();
        return new SlackMessageService(
                Slack.getInstance(config, new SlackHttpClient(http)),
                credentials,
                (_, _, _) -> {},
                new SlackRateLimitTracker(metrics),
                EgressGuards.open(),
                new SlackMetrics(metrics),
                SlackTime.SYSTEM);
    }
}
