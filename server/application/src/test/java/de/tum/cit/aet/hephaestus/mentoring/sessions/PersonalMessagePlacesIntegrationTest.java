package de.tum.cit.aet.hephaestus.mentoring.sessions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.actions.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageUse;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DeliveryId;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.MessageId;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackRequests;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackAccess;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.webhook.SlackMessageEvents;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.node.JsonNodeFactory;

class PersonalMessagePlacesIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private PersonalMessagePlaces places;

    @Test
    void thePlaceStaysWithTheOriginalSenderAndChannelThroughRetriesEditsAndDeletion() {
        String slug = "personal-" + System.nanoTime();
        var workspace = createWorkspace(slug, "Personal messages", slug, AccountType.ORG, persistUser(slug + "-owner"));
        long owner = ownerOf(workspace);
        long other = Objects.requireNonNull(persistAccount("Other").getId());
        var connection = ConnectionFixtures.slack(workspace.getId(), new SlackConfig("T1", "UBOT", null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        var receiver = new Receiver(
                workspace.getId(), connections.saveAndFlush(connection).getId());
        assertThat(places.remember(input(receiver, owner, "D1", "U1", "2", EventType.COMMENT_EDITED)))
                .isEmpty();
        var first = input(receiver, owner, "D1", "U1", "1", EventType.COMMENT_ADDED);
        var original = places.remember(first).orElseThrow();
        assertThat(places.remember(first)).contains(original);
        assertThat(places.find(workspace.getId(), other, original.id())).isEmpty();
        assertThat(places.remember(input(receiver, other, "D1", "U1", "2", EventType.COMMENT_EDITED)))
                .isEmpty();
        assertThat(places.remember(input(receiver, owner, "D1", "U2", "2", EventType.COMMENT_EDITED)))
                .isEmpty();
        var elsewhere = places.remember(input(receiver, owner, "D2", "U1", "1", EventType.COMMENT_ADDED))
                .orElseThrow();
        assertThat(elsewhere.id()).isNotEqualTo(original.id());
        assertThat(places.find(workspace.getId(), owner, original.id())).contains(original);
        UUID answer = UUID.randomUUID();
        assertThat(places.claim(original, answer, "send", false).send()).isTrue();
        assertThat(places.claim(original, answer, "send", false).send()).isFalse();
        places.complete(original, answer, "send", "receipt", false);
        var retry = places.claim(original, answer, "send", false);
        assertThat(retry.send()).isFalse();
        assertThat(retry.nativeId()).isEqualTo("receipt");
        assertThat(places.claim(elsewhere, answer, "redirect", false).state()).isEqualTo("refused");
        var edited = places.remember(input(receiver, owner, "D1", "U1", "3", EventType.COMMENT_EDITED))
                .orElseThrow();
        assertThat(edited.id()).isEqualTo(original.id());
        assertThat(places.remember(input(receiver, owner, "D1", "U1", "2", EventType.COMMENT_EDITED)))
                .isEmpty();
        assertThat(places.claim(original, answer, "stale", false).send()).isFalse();
        var correction = places.claim(edited, answer, "edit", false);
        assertThat(correction.send()).isTrue();
        assertThat(correction.nativeId()).isEqualTo("receipt");
        places.complete(edited, answer, "edit", "receipt", false);
        var removed = places.remember(input(receiver, owner, "D1", "U1", "1", EventType.COMMENT_REMOVED))
                .orElseThrow();
        assertThat(removed.removed()).isTrue();
        assertThat(places.claim(removed, answer, "delete", true).send()).isTrue();
        places.complete(removed, answer, "delete", "receipt", true);
        assertThat(places.claim(removed, answer, "delete", true).send()).isFalse();
        assertThat(places.claim(removed, answer, "retry", false).send()).isFalse();
        assertThat(places.remember(first)).isEmpty();
        assertThat(places.find(workspace.getId(), owner, elsewhere.id())).contains(elsewhere);
        places.withdraw(workspace.getId(), "T2", "D2", "1790000000.000001");
        assertThat(places.find(workspace.getId(), owner, elsewhere.id())).contains(elsewhere);
        places.withdraw(workspace.getId(), "T1", "D2", "1790000000.000001");
        assertThat(places.find(workspace.getId(), owner, elsewhere.id())
                        .orElseThrow()
                        .removed())
                .isTrue();
        places.erase(receiver);
        assertThat(places.find(workspace.getId(), owner, original.id())).isEmpty();
        assertThat(places.find(workspace.getId(), owner, elsewhere.id())).isEmpty();
    }

    @Autowired
    private TransactionTemplate transactions;

    @Test
    void shouldSendAnAnswerOnlyToTheSamePersonInTheirDirectMessage() {
        String slug = "answer-" + System.nanoTime();
        var workspace = createWorkspace(slug, "Personal messages", slug, AccountType.ORG, persistUser(slug + "-owner"));
        long owner = ownerOf(workspace);
        long other = Objects.requireNonNull(persistAccount("Unrelated").getId());
        long ws = workspace.getId();
        var connection = ConnectionFixtures.slack(ws, new SlackConfig("T1", "UBOT", null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        long id = connections.saveAndFlush(connection).getId();
        var receiver = new Receiver(ws, id);
        var place = places.remember(input(receiver, owner, "D1", "U1", "1", EventType.COMMENT_ADDED))
                .orElseThrow();
        var otherPlace = places.remember(input(receiver, owner, "D2", "U1", "1", EventType.COMMENT_ADDED))
                .orElseThrow();

        MessageTeams teams = mock();
        AccountIdentityQuery identities = mock();
        AccountMembershipQuery members = mock();
        var token = new ConnectionFencingToken(id, IntegrationKind.SLACK, 1, 1);
        when(teams.findUse(ws, id))
                .thenReturn(new MessageUse(new MessageTeam(ws, "T1", "UBOT", token, Instant.EPOCH), false));
        when(members.isActiveMember(ws, owner)).thenReturn(true);
        var events = new SlackMessageEvents(teams, identities, members, workspaceId -> Set.of());
        Integration.Connect connect = mock();
        when(connect.provider()).thenReturn("slack");
        Integration<Void, Void, SlackMessageEvents.Delivery, SlackAccess.Scope> provider =
                new Integration<>(connect, mock(), mock(), SlackAccess.Scope::new, events, List.of());
        ObjectProvider<Integration<?, ?, ?, ?>> providers = mock();
        when(providers.stream()).thenAnswer(call -> Stream.of(provider));
        ConnectionClients clients = mock();
        Requests.Transport recording = mock();
        when(recording.principal()).thenReturn(new Requests.Principal(ws, id, 5, "slack", "T1", "UBOT"));
        var client = new Requests.ConnectionClient(receiver, recording, Set.of());
        when(clients.open(receiver)).thenReturn(client);
        var writes = new ArrayList<String>();
        when(recording.change(any(), any())).thenAnswer(call -> {
            Requests.Change<?, ?> operation = call.getArgument(0);
            SlackRequests.Write write = call.getArgument(1);
            write.permit().admit(operation);
            assertThat(write.thread()).isEqualTo(new SlackRequests.Direct("D1", null));
            writes.add(operation.operation() + "/" + write.stamp());
            return new SlackRequests.Result(true, "1790000002.000002", "D1");
        });
        OutboundEgressGuard egress = mock();
        when(egress.deliveryAllowed(any())).thenReturn(true);
        var replies = new SessionReplies(clients, providers, places, transactions, egress);
        var body = JsonNodeFactory.instance
                .objectNode()
                .put("message", UUID.randomUUID().toString())
                .put("key", "original")
                .put("text", "Check the pull request.");
        var to =
                body.putObject("to").put("kind", "tool").put("place", place.id().toString());
        assertThat(replies.reply(ws, other, body).path("state").asString()).isEqualTo("refused");
        when(identities.resolveActiveAccountId(5L, "U1", "T1")).thenReturn(Optional.empty());
        assertThat(replies.reply(ws, owner, body).path("state").asString()).isEqualTo("refused");
        when(identities.resolveActiveAccountId(5L, "U1", "T1")).thenReturn(Optional.of(other));
        assertThat(replies.reply(ws, owner, body).path("state").asString()).isEqualTo("refused");
        assertThat(writes).isEmpty();
        when(identities.resolveActiveAccountId(5L, "U1", "T1")).thenReturn(Optional.of(owner));
        when(egress.deliveryAllowed(any())).thenReturn(false);
        assertThat(replies.reply(ws, owner, body).path("state").asString()).isEqualTo("refused");
        assertThat(writes).isEmpty();
        when(egress.deliveryAllowed(any())).thenReturn(true);
        to.put("channel", "D2");
        assertThatThrownBy(() -> replies.reply(ws, owner, body)).isInstanceOf(IllegalArgumentException.class);
        to.remove("channel");
        assertThat(replies.reply(ws, owner, body).path("state").asString()).isEqualTo("confirmed");
        assertThat(replies.reply(ws, owner, body).path("state").asString()).isEqualTo("confirmed");
        to.put("place", otherPlace.id().toString());
        assertThat(replies.reply(ws, owner, body).path("state").asString()).isEqualTo("refused");
        to.put("place", place.id().toString());
        body.put("key", "edit").put("text", "Check the review.");
        assertThat(replies.reply(ws, owner, body).path("state").asString()).isEqualTo("confirmed");
        body.put("key", "remove").remove("text");
        assertThat(replies.reply(ws, owner, body).path("state").asString()).isEqualTo("confirmed");
        assertThat(replies.reply(ws, owner, body).path("state").asString()).isEqualTo("confirmed");
        assertThat(writes)
                .containsExactly("chat.postMessage/", "chat.update/1790000002.000002", "chat.delete/1790000002.000002");
    }

    private static Observation.DirectMessage input(
            Receiver receiver, long account, String channel, String user, String revision, EventType type) {
        var fact = new Observation(
                type,
                null,
                "posted",
                Optional.of(new ProviderVersion(revision)),
                Optional.of(channel),
                Optional.of(new MessageId("1790000000.000001")),
                Optional.empty(),
                Observation.Actor.PERSON,
                Optional.of(user),
                Optional.of(Instant.EPOCH),
                Observation.Address.DIRECT);
        var cause = new Observation.Cause(receiver, Optional.empty(), "inbox:1", Instant.EPOCH);
        return new Observation.DirectMessage(
                account,
                new Observation.Observed(cause, Optional.of(new DeliveryId("1")), fact),
                "T1",
                new Observation.DirectInput("Body stays in the inbox", false));
    }
}
