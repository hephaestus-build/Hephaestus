package de.tum.cit.aet.hephaestus.mentoring.runtime;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.integrations.Observation;
import de.tum.cit.aet.hephaestus.connections.integrations.Observation.Kind;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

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
        long other = persistAccount("Other").getId();
        var connection = ConnectionFixtures.slack(workspace.getId(), new SlackConfig("T1", "UBOT", null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        var receiver = new Receiver(
                workspace.getId(), connections.saveAndFlush(connection).getId());
        var first = input(receiver, owner, "D1", "U1", "1", Kind.MESSAGE_ADDED);
        var original = places.remember(first).orElseThrow();
        assertThat(places.remember(first)).contains(original);
        assertThat(places.find(workspace.getId(), other, original.id())).isEmpty();
        assertThat(places.remember(input(receiver, other, "D1", "U1", "2", Kind.MESSAGE_EDITED)))
                .isEmpty();
        assertThat(places.remember(input(receiver, owner, "D1", "U2", "2", Kind.MESSAGE_EDITED)))
                .isEmpty();
        var elsewhere = places.remember(input(receiver, owner, "D2", "U1", "1", Kind.MESSAGE_ADDED))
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
        var edited = places.remember(input(receiver, owner, "D1", "U1", "3", Kind.MESSAGE_EDITED))
                .orElseThrow();
        assertThat(edited.id()).isEqualTo(original.id());
        assertThat(places.remember(input(receiver, owner, "D1", "U1", "2", Kind.MESSAGE_EDITED)))
                .isEmpty();
        assertThat(places.claim(original, answer, "stale", false).send()).isFalse();
        var correction = places.claim(edited, answer, "edit", false);
        assertThat(correction.send()).isTrue();
        assertThat(correction.nativeId()).isEqualTo("receipt");
        places.complete(edited, answer, "edit", "receipt", false);
        var removed = places.remember(input(receiver, owner, "D1", "U1", "1", Kind.MESSAGE_REMOVED))
                .orElseThrow();
        assertThat(removed.removed()).isTrue();
        assertThat(places.claim(removed, answer, "delete", true).send()).isTrue();
        places.complete(removed, answer, "delete", "receipt", true);
        assertThat(places.claim(removed, answer, "delete", true).send()).isFalse();
        assertThat(places.claim(removed, answer, "retry", false).send()).isFalse();
        assertThat(places.remember(first)).isEmpty();
        assertThat(places.find(workspace.getId(), owner, elsewhere.id())).contains(elsewhere);
    }

    private static Observation.DirectMessage input(
            Receiver receiver, long account, String channel, String user, String revision, Kind kind) {
        var fact = new Observation(
                kind,
                null,
                "posted",
                Optional.of(revision),
                Optional.of(channel),
                Optional.of("1790000000.000001"),
                Optional.empty(),
                Observation.Actor.PERSON,
                Optional.of(user),
                Optional.of(Instant.EPOCH),
                Observation.Address.DIRECT);
        var cause = new Observation.Cause(receiver, Optional.empty(), "inbox:1", Instant.EPOCH);
        return new Observation.DirectMessage(
                account,
                new Observation.Observed(cause, Optional.of("1"), fact),
                new Observation.DirectInput("Body stays in the inbox", false));
    }
}
