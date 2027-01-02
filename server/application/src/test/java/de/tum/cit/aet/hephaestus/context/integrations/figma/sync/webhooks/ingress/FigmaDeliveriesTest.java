package de.tum.cit.aet.hephaestus.context.integrations.figma.sync.webhooks.ingress;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionWebhooks;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookRoutingProperties;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSignatureVerifier.VerificationResult;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSignatureVerifier.WebhookRequest;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaNotice;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEvent;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventReceiver;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class FigmaDeliveriesTest {
    private final JsonMapper json = JsonMapper.builder().build();
    private final ConnectionWebhooks webhooks = mock(ConnectionWebhooks.class);
    private final FigmaDeliveries verifier =
            new FigmaDeliveries(new WebhookRoutingProperties(UUID.randomUUID().toString(), null), json, webhooks);
    private final UUID registration = UUID.randomUUID();
    private final UUID hook = UUID.randomUUID();
    private final UUID selection = UUID.randomUUID();
    private final String route = verifier.signingKey().orElseThrow().id() + "/" + registration;
    private final String passcode =
            FigmaDeliveries.passcode(verifier.signingKey().orElseThrow(), route, hook);

    private WebhookRequest delivery(String type, String code, UUID destination) {
        String body = """
                {"event_type":"%s","webhook_id":"22","file_key":"abc","comment_id":"32","comment":[{"text":"private"}],
                "timestamp":"2020-02-23T20:27:16Z","passcode":"%s"}
                """.formatted(type, code);
        return new WebhookRequest(
                "/" + route + "/" + destination, null, body.getBytes(StandardCharsets.UTF_8), Map.of());
    }

    @Test
    void authenticateBeforeAcknowledgingEvenAPing() {
        assertThat(verifier.verify(delivery("PING", "wrong", hook))).isInstanceOf(VerificationResult.Invalid.class);
        assertThat(verifier.verify(delivery("FILE_COMMENT", passcode, UUID.randomUUID())))
                .isInstanceOf(VerificationResult.Invalid.class);
        assertThat(verifier.verify(delivery("PING", passcode, hook)))
                .isInstanceOf(VerificationResult.RespondImmediately.class);
        assertThat(verifier.verify(delivery("UNKNOWN", passcode, hook))).isInstanceOf(VerificationResult.Invalid.class);
    }

    @Test
    void retriesShareOneDeliveryWithoutStoringTheSecretOrContentAndRevocationStopsReplay() {
        var request = delivery("FILE_COMMENT", passcode, hook);
        var verified = (VerificationResult.Verified) verifier.verify(request);
        var retry = (VerificationResult.Verified) verifier.verify(request);
        assertThat(verified.bareAnswer()).isTrue();
        assertThat(verified.deliveryKey().get()).isEqualTo(retry.deliveryKey().get());
        byte[] content = Objects.requireNonNull(verified.content()).get();
        assertThat(new String(content, StandardCharsets.UTF_8)).doesNotContain("private", "passcode", passcode);
        var subject = verified.event().apply(json.readTree(content)).subject();
        var event = new ProviderEvent(
                subject,
                new ProviderEvent.Details(
                        null, null, new ProviderEvent.Subscription(route), List.of("abc"), Map.of(), 12L),
                content,
                Instant.EPOCH);
        var subscription = new WebhookSet.Hook(hook, null, "22", null, selection + "/file:abc/FILE_COMMENT");
        var stored = new WebhookSet(registration, WebhookSet.Target.SUBSCRIPTION, route, List.of(subscription));
        when(webhooks.find(1L, 12L)).thenReturn(stored, WebhookSet.NONE);
        assertThat(verifier.prove(1L, event)).isInstanceOfSatisfying(FigmaNotice.class, notice -> {
            assertThat(notice.comment()).contains("32");
            assertThat(notice.selection()).isEqualTo(selection);
        });
        assertThat(verifier.prove(1L, event)).isNull();
    }

    @Test
    void scheduledAndDelayedCommentShareTheInboxKeyAndRequireTheSameSelection() {
        var request = delivery("FILE_COMMENT", passcode, hook);
        var verified = (VerificationResult.Verified) verifier.verify(request);
        var event = verified.event()
                .apply(json.readTree(Objects.requireNonNull(verified.content()).get()));
        var subscription = new WebhookSet.Hook(hook, null, "22", null, selection + "/file:abc/FILE_COMMENT");
        var updates = new WebhookSet.Hook(UUID.randomUUID(), null, "23", null, selection + "/file:abc/FILE_UPDATE");
        var stored =
                new WebhookSet(registration, WebhookSet.Target.SUBSCRIPTION, route, List.of(subscription, updates));
        when(webhooks.find(1L, 12L)).thenReturn(stored);
        var inbox = mock(ProviderEventReceiver.class);
        ObjectProvider<ProviderEventReceiver> receivers = mock();
        when(receivers.getObject()).thenReturn(inbox);
        var sync = new FigmaMissedEvents(webhooks, json, receivers);
        var receiver = new Receiver(1, 12);
        assertThat(sync.subscription(receiver, UUID.randomUUID(), "file:abc", "abc"))
                .isEmpty();
        assertThat(sync.subscription(receiver, selection, "file:other", "other"))
                .isEmpty();
        sync.subscription(receiver, selection, "file:abc", "abc").orElseThrow().comment("32", Instant.EPOCH);
        verify(inbox)
                .receive(
                        eq(IntegrationKind.FIGMA),
                        eq(event),
                        eq(verified.deliveryKey().get()),
                        any(byte[].class));
        when(webhooks.find(1L, 12L)).thenReturn(WebhookSet.NONE);
        assertThat(sync.subscription(receiver, selection, "file:abc", "abc")).isEmpty();
    }
}
