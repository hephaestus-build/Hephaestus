package de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item;

import static de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures.messageUse;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.identities.dto.AccountRefDTO;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadProjection.ThreadReadability;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.EvidencePiece;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.EvidenceReader;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.item.ChannelReaders;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageDetails;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.context.queries.people.PersonKeys;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentMatchers;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class MessageEvidenceTest {
    private final MessageTeams teams = mock();
    private final SlackThreadRepository threads = mock();
    private final SlackThreadRepository.SettledCandidateRow thread = mock();
    private final SlackMessageRepository messages = mock();
    private final SlackThreadProjector projection = mock();
    private final JsonMapper json = new JsonMapper();
    private final ThreadReferences references = mock();
    private static final Instant NOW = Instant.ofEpochSecond(15);
    private final ChannelReaders readers = mock();
    private final GitProviderRegistry providers = mock();
    private final AccountIdentityQuery identities = mock();
    private final PersonKeys people = mock();
    private final MessageEvidence evidence = new MessageEvidence(
            teams,
            threads,
            messages,
            projection,
            json,
            references,
            Optional.of(readers),
            Clock.fixed(NOW, ZoneOffset.UTC),
            new ShownAuthors(providers, identities, people),
            TransactionOperations.withoutTransaction());
    private final ItemRef item = new ItemRef(1, 2, ThreadEvents.THREAD, 20L);
    private final EvidenceReader.Citation citation = new EvidenceReader.Citation(
            ThreadItemDescriptor.RECORD_SOURCE,
            "context/conversation_thread.json#/messages/2/text",
            null,
            null,
            1,
            1,
            "Hello",
            CanonicalDigest.sha256Hex("Hello"));
    private final EvidenceReader.Request request;

    MessageEvidenceTest() {
        var payload = json.createObjectNode();
        var rows = payload.putArray("messages");
        rows.addObject().put("text", "Bearer secret").put("ts", "1").put("author", "A");
        rows.addObject().put("text", "Left out");
        rows.addObject()
                .put("text", "Hello")
                .put("ts", "3")
                .put("author", "C")
                .put("accountId", "9")
                .put("authorName", "Name at the review");
        rows.addObject().put("text", "<script>").put("ts", "4").put("author", "D");
        rows.addObject().put("text", "x".repeat(4100)).put("ts", "5").put("author", "E");
        rows.addObject().put("text", "outside").put("ts", "6").put("author", "F");
        when(projection.threadPayload(1, "T", "C", "1")).thenReturn(payload);
        var version = ThreadEvents.version(json.writeValueAsBytes(payload), "6");
        request = new EvidenceReader.Request(item, 7, version.value(), Instant.EPOCH, Set.of(), citation, false);
    }

    @BeforeEach
    void authorize() {
        when(threads.threadId(item)).thenReturn(3L);
        when(readers.check(1, 7, 3))
                .thenReturn(Optional.of((account, team, channel) ->
                        account == 7 && team.workspaceId() == 1 && team.teamId().equals("T") && channel.equals("C")));
        when(teams.findUse(1, 20))
                .thenReturn(messageUse(new WorkspaceConnectionRef(IntegrationKind.SLACK, 1, "T", 20)));
        when(threads.findConsentedCandidateRow(1, 3)).thenReturn(Optional.of(thread));
        when(thread.getConnectionId()).thenReturn(20L);
        when(thread.getWorkspaceId()).thenReturn(1L);
        when(thread.getSlackTeamId()).thenReturn("T");
        when(thread.getSlackChannelId()).thenReturn("C");
        when(thread.getSlackThreadTs()).thenReturn("1");
        when(thread.getLastTs()).thenReturn("6");
        when(references.whole(1, List.of(item)))
                .thenReturn(Map.of(2L, new ProviderReference.Origin("20", "tool", "Tool", null).tool("thread", false)));
        when(projection.permitsReader(1, 7, "T")).thenReturn(true);
        when(projection.threadReadability(1, "T", "C", "1")).thenReturn(ThreadReadability.READABLE);
        when(messages.fitsEvidenceWindow(1, "T", "C", "1")).thenReturn(true);
        for (int i = 1; i <= 6; i++)
            when(projection.sourceEffectiveAt(Integer.toString(i))).thenReturn(Instant.ofEpochSecond(i));
    }

    private EvidencePiece open() {
        return evidence.authorize(request).map(read -> read.get()).orElse(EvidencePiece.UNAVAILABLE);
    }

    @Test
    void shouldNameAnAuthorOnlyWhileTheWorkspaceShowsThem() {
        var member = new AccountRefDTO("9", Account.Status.ACTIVE, "Name now", null, List.of());
        when(providers.findServerId("SLACK", "https://slack.com")).thenReturn(Optional.of(5L));
        when(identities.resolveActiveAccountIds(5L, Set.of("C"), "T")).thenReturn(Map.of("C", 9L));
        when(people.standing(1, List.of())).thenReturn(new PersonKeys.Standing(Map.of(9L, member), Set.of(), null));
        assertThat(author()).contains("Name now").doesNotContain("Name at the review");

        // Hidden, gone, or the Slack user belongs to another account now: the stored name is not shown either.
        when(people.standing(1, List.of())).thenReturn(new PersonKeys.Standing(Map.of(9L, member), Set.of(9L), null));
        assertThat(author()).doesNotContain("Name");
        when(people.standing(1, List.of())).thenReturn(new PersonKeys.Standing(Map.of(), Set.of(), null));
        assertThat(author()).doesNotContain("Name");
        when(people.standing(1, List.of())).thenReturn(new PersonKeys.Standing(Map.of(8L, member), Set.of(), null));
        when(identities.resolveActiveAccountIds(5L, Set.of("C"), "T")).thenReturn(Map.of("C", 8L));
        assertThat(author()).doesNotContain("Name");
    }

    private String author() {
        return ((EvidencePiece.Message) open())
                .turns().stream()
                        .filter(turn -> turn.text().equals("Hello"))
                        .findFirst()
                        .orElseThrow()
                        .author()
                        .toString();
    }

    @Test
    void shouldRequireProofForTheSameChannelBeforeReadingBodies() {
        when(thread.getSlackChannelId()).thenReturn("C2");
        assertThat(open()).isEqualTo(EvidencePiece.UNAVAILABLE);
        when(thread.getSlackChannelId()).thenReturn("C");
        when(readers.check(1, 7, 3)).thenReturn(Optional.empty());
        assertThat(open()).isEqualTo(EvidencePiece.UNAVAILABLE);
        when(readers.check(1, 7, 3)).thenReturn(Optional.of((reader, team, channel) -> false));
        assertThat(open()).isEqualTo(EvidencePiece.UNAVAILABLE);
        verifyNoInteractions(messages);
    }

    @Test
    void shouldShowOnlyConfirmedMessagesOfAnOlderThreadAndRecheckItsVersion() {
        var limit = NOW.minus(Duration.ofDays(89));
        when(projection.sourceEffectiveAt("1")).thenReturn(limit.minusSeconds(2));
        var verified = new SlackMessageDetails(Map.of(), Map.of());
        when(readers.confirm(ArgumentMatchers.any(), ArgumentMatchers.eq("C"), ArgumentMatchers.any()))
                .thenReturn(Map.of("3", verified));
        when(projection.sourceEffectiveAt("4")).thenReturn(NOW.plusSeconds(1));
        assertThat(open()).isInstanceOfSatisfying(EvidencePiece.Message.class, m -> {
            assertThat(m.turns()).extracting(EvidencePiece.Turn::text).containsExactly("Hello");
            assertThat(m.selected()).isZero();
        });
        when(projection.sourceEffectiveAt("3")).thenReturn(limit.minusSeconds(1));
        assertThat(open())
                .isInstanceOfSatisfying(
                        EvidencePiece.Message.class,
                        m -> assertThat(m.turns())
                                .extracting(EvidencePiece.Turn::text)
                                .containsExactly("Hello"));
        var authorized = evidence.authorize(request).orElseThrow();
        when(thread.getLastTs()).thenReturn("7");
        assertThat(authorized.get()).isEqualTo(EvidencePiece.UNAVAILABLE);
        when(thread.getLastTs()).thenReturn("6");
        when(readers.confirm(ArgumentMatchers.any(), ArgumentMatchers.eq("C"), ArgumentMatchers.any()))
                .thenReturn(Map.of());
        assertThat(open()).isInstanceOfSatisfying(EvidencePiece.Message.class, m -> {
            assertThat(m.turns()).isEmpty();
            assertThat(m.selected()).isEqualTo(-1);
            assertThat(m.omissions()).containsExactly("Slack couldn’t confirm this message.");
        });
    }

    @Test
    void shouldSelectAfterFilteringWhenANeighborRefuses() {
        assertThat(open()).isInstanceOfSatisfying(EvidencePiece.Message.class, m -> {
            assertThat(m.selected()).isOne();
            assertThat(m.turns())
                    .extracting(EvidencePiece.Turn::text)
                    .containsExactly("Bearer ***", "Hello", "<script>");
        });
    }

    @ParameterizedTest
    @EnumSource(value = ThreadReadability.class, names = "READABLE", mode = EnumSource.Mode.EXCLUDE)
    void shouldWithholdWhenThreadIsClosed(ThreadReadability reason) {
        when(projection.threadReadability(1, "T", "C", "1")).thenReturn(reason);
        assertThat(open()).isEqualTo(EvidencePiece.UNAVAILABLE);
    }

    @Test
    void shouldWithholdWhenReaderLeavesOrOptsOut() {
        when(references.whole(1, List.of(item))).thenReturn(Map.of());
        assertThat(open()).isEqualTo(EvidencePiece.UNAVAILABLE);
        when(references.whole(1, List.of(item)))
                .thenReturn(Map.of(2L, new ProviderReference.Origin("20", "tool", "Tool", null).tool("thread", false)));
        when(projection.permitsReader(1, 7, "T")).thenReturn(false);
        assertThat(open()).isEqualTo(EvidencePiece.UNAVAILABLE);
    }

    @Test
    void shouldWithholdWhenTeamOrChannelOrWorkspaceChanges() {
        when(thread.getConnectionId()).thenReturn(21L);
        assertThat(open()).isEqualTo(EvidencePiece.UNAVAILABLE);
        when(thread.getWorkspaceId()).thenReturn(2L);
        assertThat(open()).isEqualTo(EvidencePiece.UNAVAILABLE);
        when(thread.getConnectionId()).thenReturn(20L);
        when(thread.getWorkspaceId()).thenReturn(1L);
        when(thread.getSlackTeamId()).thenReturn("other");
        assertThat(open()).isEqualTo(EvidencePiece.UNAVAILABLE);
        when(threads.findConsentedCandidateRow(1, 3)).thenReturn(Optional.empty());
        assertThat(open()).isEqualTo(EvidencePiece.UNAVAILABLE);
    }

    @Test
    void shouldWithholdWhenOverBudgetOrEdited() {
        when(messages.fitsEvidenceWindow(1, "T", "C", "1")).thenReturn(false);
        assertThat(open()).isEqualTo(EvidencePiece.UNAVAILABLE);
        when(messages.fitsEvidenceWindow(1, "T", "C", "1")).thenReturn(true);
        when(thread.getLastTs()).thenReturn("7");
        assertThat(open()).isEqualTo(EvidencePiece.UNAVAILABLE);
    }
}
