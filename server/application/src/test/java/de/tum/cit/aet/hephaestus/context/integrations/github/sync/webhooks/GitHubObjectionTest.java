package de.tum.cit.aet.hephaestus.context.integrations.github.sync.webhooks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DeliveryId;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventRouter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.MessageId;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubRequests;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubDeliveries;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubDiscussion;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubManifest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubObservations;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubSubjects;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewcomment.dto.GitHubPullRequestReviewCommentEventDTO;
import de.tum.cit.aet.hephaestus.testconfig.TestEventAttempt;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpHeaders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class GitHubObjectionTest {
    @Test
    void routesOneConfirmedReplyToTheFindingOnItsParentEvenWhenItsWebhookIsRetried() {
        var payload = JsonMapper.builder()
                .disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
                .build()
                .readValue("""
            {"action":"created","repository":{"full_name":"org/repo"},"pull_request":{"number":12},
             "comment":{"id":9,"user":{"id":11,"login":"author"},"in_reply_to_id":7,"body":"Is this still true?"}}
            """, GitHubPullRequestReviewCommentEventDTO.class);
        var subjects = mock(GitHubSubjects.class);
        when(subjects.byNumber(1, 2, "org/repo", 12))
                .thenReturn(Optional.of(new GitHubSubjects.Subject(
                        4, "node", "org/repo", 12, new ItemKind(ItemKind.GITHUB_PULL_REQUEST))));
        Integration<?, ?, GitHubObservations.Change, ?> integration = mock();
        when(integration.provider()).thenReturn("github");
        when(integration.listen()).thenReturn(new GitHubObservations());
        ItemParts<?> parts = mock();
        when(parts.kinds()).thenReturn(new GitHubManifest().kinds());
        Integration.Read<?> read = mock();
        doReturn(parts).when(read).parts();
        doReturn(read).when(integration).read();
        var routing = mock(EventRouter.Routing.class);
        var owner = new Requests.Principal(1, 2, 3, "github", "", "5");
        var receiver = new Requests.Receiver(1, 2);
        var client = mock(Requests.ConnectionClient.class);
        var clients = mock(ConnectionClients.class);
        when(clients.open(receiver)).thenReturn(client);
        when(client.receiver()).thenReturn(receiver);
        when(client.principal()).thenReturn(owner);
        var conversation = new GitHubRequests.Conversation("org/repo", 12, true, Optional.empty());
        var reply = new GitHubRequests.Message(
                9, new GitHubRequests.Author(11), "Is this still true?", null, 7L, Instant.EPOCH, null);
        var parent = new GitHubRequests.Message(
                7, new GitHubRequests.Author(5), "A finding", null, null, Instant.EPOCH, null);
        when(client.send(GitHubRequests.MESSAGES, conversation))
                .thenThrow(WebClientResponseException.create(404, "Not Found", HttpHeaders.EMPTY, new byte[0], null))
                .thenReturn(List.of(parent))
                .thenReturn(List.of(parent, reply));
        var state = Optional.of(new Integration.State(new ProviderVersion("head"), "readers", "review:9", "open"));
        when(integration.current(client, "4", Optional.of("7"))).thenReturn(state);
        var finding = new EventRouter.Finding("finding", new ProviderVersion("previous"));
        when(routing.facts(any(), eq(owner), eq(state)))
                .thenReturn(new EventRouter.Facts(
                        true,
                        true,
                        Optional.empty(),
                        true,
                        true,
                        false,
                        true,
                        Optional.empty(),
                        Set.of(finding),
                        Set.of()));
        var transactions = new TransactionTemplate(mock(PlatformTransactionManager.class));
        var discussion = mock(GitHubDiscussion.class);
        var pin = ItemParts.Address.item(ItemKind.GITHUB_PULL_REQUEST, "4")
                .part(PartType.COMMENT, "review:9")
                .at("comment-version");
        when(discussion.pin(eq(client), any(), eq(conversation), eq(reply))).thenReturn(Optional.of(pin));
        var deliveries = new GitHubDeliveries(subjects, discussion, integration, routing, clients, transactions);
        var handler = new GitHubPullRequestReviewCommentEventHandler(mock(), mock(), mock(), deliveries);
        var steps = mock(EventSteps.class);
        when(steps.eventReceipt()).thenReturn(Instant.EPOCH);
        when(steps.eventId()).thenReturn(42L);
        when(steps.claimEvent()).thenReturn(true);
        // GitHub no longer shows the item at first. Then the reply is missing, then it matches twice, the second time
        // with a different delivery ID.
        TestEventAttempt.handleIn(1L, 2L, handler, payload, steps);
        TestEventAttempt.handleIn(1L, 2L, handler, payload, steps);
        verify(steps, never()).claimEvent();
        TestEventAttempt.handleIn(1L, 2L, handler, payload, steps);
        when(steps.eventId()).thenReturn(43L);
        TestEventAttempt.handleIn(1L, 2L, handler, payload, steps);
        var route = ArgumentCaptor.forClass(EventRouter.Route.class);
        verify(routing, times(2)).apply(route.capture(), eq(owner), eq(state));
        var received = route.getValue();
        assertThat(received.effect()).isEqualTo(EventRouter.Effect.RECHECK);
        assertThat(received.source().event().messageAddress()).contains(pin);
        assertThat(received.finding()).contains(finding);
        assertThat(received.source().cause().id()).startsWith("message:");
        assertThat(route.getAllValues())
                .extracting(r -> r.source().cause().id())
                .containsOnly(received.source().cause().id());
        assertThat(route.getAllValues())
                .extracting(r -> r.source().delivery())
                .containsExactly(Optional.of(new DeliveryId("42")), Optional.of(new DeliveryId("43")));
        assertThat(received.source().event().parent()).contains(new MessageId("review:7"));
        assertThat(received.source().event().message()).contains(new MessageId("review:9"));
        assertThat(received.source().event().thread()).contains("7");
    }
}
