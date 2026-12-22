package de.tum.cit.aet.hephaestus.mentor.slack.messaging;

import com.slack.api.Slack;
import com.slack.api.util.http.SlackHttpClient;
import de.tum.cit.aet.hephaestus.connections.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.connections.slack.credentials.SlackCredentialProvider;
import de.tum.cit.aet.hephaestus.mentor.slack.SlackProperties;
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
                new OutboundEgressGuard(() -> false, () -> false),
                new SlackMetrics(metrics),
                SlackTime.SYSTEM);
    }
}
