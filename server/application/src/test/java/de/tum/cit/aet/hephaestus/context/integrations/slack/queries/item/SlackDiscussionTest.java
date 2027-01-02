package de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item;

import static de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures.messageUse;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.ItemOrigins;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.item.ChannelReaders;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageDetails;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackDependencies;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRows;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.ItemFixtures;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.ObjectMapper;

class SlackDiscussionTest extends BaseUnitTest {
    private static final String ROOT = "1790000000.000001";
    private static final String REPLY = "1790000000.000002";
    private final ChannelReaders live = mock();
    private final MessageTeams teams = mock();
    private final SlackThreadRepository threads = mock();
    private final SlackThreadRepository.SettledCandidateRow thread = mock();
    private final SlackMessageRepository messages = mock();
    private final SlackThreadRows rows = mock();
    private final SlackThreadProjector projector = mock();
    private final ThreadItemSource source = mock();
    private final GitProviderRegistry providers = mock();
    private final ObjectMapper json = new ObjectMapper();
    private final ShownAuthors authors = mock();
    private final SlackDiscussion discussion = new SlackDiscussion(
            live,
            teams,
            threads,
            messages,
            rows,
            source,
            projector,
            providers,
            json,
            Clock.fixed(Instant.ofEpochSecond(1790000010), ZoneOffset.UTC),
            TransactionOperations.withoutTransaction(),
            authors);
    private final WorkspaceConnectionRef connection = new WorkspaceConnectionRef(IntegrationKind.SLACK, 7, "T1", 21);
    private final ItemRef item = new ItemRef(7, 41, ThreadEvents.THREAD, 21L);
    private final SourceOperations.Access access = new SourceOperations.Access(7, 55, "review", "1", 1, "PERSONAL");

    @Test
    void shouldUseTheVerifiedTeamAndIdentifyTheRootOfAReply() {
        var old = messageUse(connection).allowed().orElseThrow();
        assertThat(SlackLinks.message(old, "C1", ROOT, REPLY)).isNull();
        var team = new MessageTeam(7, "T1", null, old.connection(), null, "https://sample.slack.com/");
        assertThat(SlackLinks.message(team, "C1", ROOT, ROOT))
                .isEqualTo("https://sample.slack.com/archives/C1/p1790000000000001");
        assertThat(SlackLinks.message(team, "C1", ROOT, REPLY))
                .isEqualTo("https://sample.slack.com/archives/C1/p1790000000000002?thread_ts=" + ROOT + "&cid=C1");
        assertThat(SlackLinks.message(team, "C1/other", ROOT, REPLY)).isNull();
    }

    @Test
    void shouldDateTheLastPermittedTurnOnlyAfterCheckingLiveAccess() {
        when(threads.threadIds(7, List.of(item))).thenReturn(Map.of(item, 19L));
        var words = mock(ItemOrigins.References.class);
        var references = new ThreadReferences(
                threads,
                teams,
                words,
                live,
                messages,
                TransactionOperations.withoutTransaction(),
                Clock.fixed(Instant.ofEpochSecond(1790000010), ZoneOffset.UTC));
        when(words.name(ThreadEvents.THREAD.value())).thenReturn(new ItemOrigins.Name("thread", "threads"));
        when(teams.findUse(7, 21)).thenReturn(messageUse(connection));
        when(threads.references(7, 21, 55, "T1", Set.of(19L))).thenReturn(List.of(19L));
        when(threads.whole(7, 21, "T1", Set.of(19L))).thenReturn(List.of(19L));
        var page = List.of(item);
        assertThat(references.references(7, 55, page)).containsOnlyKeys(41L);
        verifyNoInteractions(live, messages);
        assertThat(references.preview(7, 55, page)).isEmpty();
        verifyNoInteractions(messages);
        when(live.checkBatch(7, 55, List.of(19L)))
                .thenReturn(Optional.of(() -> Map.of(
                        19L,
                        new ChannelReaders.Checked(
                                messageUse(connection).allowed().orElseThrow(), thread))));
        when(thread.getSlackTeamId()).thenReturn("T1");
        when(thread.getSlackChannelId()).thenReturn("C1");
        when(thread.getSlackThreadTs()).thenReturn(ROOT);
        when(thread.getConnectionId()).thenReturn(21L);
        var activity = mock(SlackMessageRepository.Activity.class);
        when(messages.activity(7, 21, "T1", Set.of(19L))).thenReturn(List.of(activity));
        when(activity.getThreadId()).thenReturn(19L);
        when(activity.getLatestTs()).thenReturn(REPLY);
        when(activity.getOpening()).thenReturn("Decision in the thread");
        var preview = Objects.requireNonNull(references.preview(7, 55, page).get(41L));
        assertThat(preview.lastActivityAt()).isEqualTo(Instant.ofEpochSecond(1790000000, 2000));
        assertThat(preview.lastActivityKind()).isEqualTo("REPLY");
        assertThat(preview.revision()).isNull();
        assertThat(((ProviderReference.Visible) preview.reference()).title()).isEqualTo("Decision in the thread");
        when(thread.getSlackThreadTs()).thenReturn("1700000000.000001");
        var older = Objects.requireNonNull(references.preview(7, 55, page).get(41L));
        assertThat(((ProviderReference.Visible) older.reference()).title()).isNull();
        when(activity.getLatestEdit()).thenReturn(Instant.ofEpochSecond(1790000001));
        assertThat(Objects.requireNonNull(references.preview(7, 55, page).get(41L))
                        .lastActivityKind())
                .isEqualTo("EDIT");
        when(thread.getConnectionId()).thenReturn(23L);
        assertThat(references.preview(7, 55, page)).isEmpty();
    }

    @Test
    void shouldWithholdOlderPlainTextUntilSlackConfirmsTheSameMessage() {
        allow(SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
        String old = "1700000000.000001";
        when(thread.getSlackThreadTs()).thenReturn(old);
        var stored = turn(old, null);
        when(rows.messages(
                        ArgumentMatchers.eq(7L),
                        ArgumentMatchers.eq(21L),
                        ArgumentMatchers.eq("T1"),
                        ArgumentMatchers.any()))
                .thenReturn(List.of(stored));
        when(live.confirm(ArgumentMatchers.any(), ArgumentMatchers.eq("C1"), ArgumentMatchers.any()))
                .thenReturn(Map.of())
                .thenReturn(Map.of(old, new SlackMessageDetails(Map.of(), Map.of())));
        assertThat(discussion.current(7, 55, item)).isEmpty();
        assertThat(discussion.current(7, 55, item).orElseThrow().messages())
                .singleElement()
                .satisfies(message -> assertThat(message.text()).isEqualTo("turn"));
    }

    @Test
    void shouldRecheckParticipationAndTheChannelAfterLookingUpMutableDetails() {
        allow(SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
        var details =
                new SlackMessageDetails(Map.of("eyes", 3), Map.of("F1", new SlackMessageDetails.File("pdf", 19, null)));
        // The row after a full part only says that there are earlier messages. Nothing of it is read.
        var newest = Stream.concat(
                        IntStream.iterate(200, stamp -> stamp > 150, stamp -> stamp - 1)
                                .mapToObj(stamp -> turn(String.format(Locale.ROOT, "1790000000.%06d", stamp), null)),
                        Stream.of(mock(SlackThreadRows.Message.class)))
                .toList();
        var opening = turn(ROOT, json.writeValueAsString(details));
        when(rows.messages(
                        ArgumentMatchers.eq(7L),
                        ArgumentMatchers.eq(21L),
                        ArgumentMatchers.eq("T1"),
                        ArgumentMatchers.argThat(part -> part != null
                                && part.channel().equals("C1")
                                && part.root().equals(ROOT)
                                && part.size() == 51)))
                .thenReturn(newest);
        when(rows.messages(7, 21, "T1", new SlackThreadRows.Part("C1", ROOT, REPLY, 1)))
                .thenReturn(List.of(opening));
        when(messages.fitsEvidenceWindow(7, "T1", "C1", ROOT)).thenReturn(false);
        when(live.confirm(ArgumentMatchers.any(), ArgumentMatchers.eq("C1"), ArgumentMatchers.any()))
                .thenReturn(Map.of(ROOT, details));
        var page = discussion.current(7, 55, item).orElseThrow();
        assertThat(page.messages()).hasSize(51);
        assertThat(page.messages().getLast().ts()).isEqualTo("1790000000.000200");
        assertThat(page.partial()).isTrue();
        var part = discussion.part(55, item, null).orElseThrow();
        assertThat(part.earlier()).isEqualTo("1790000000.000151");
        assertThat(part.discussion().partial()).isFalse();
        var facts = page.messages().getFirst().details();
        assertThat(facts).isNotNull();
        assertThat(facts.reactions()).containsEntry("eyes", 3);
        assertThat(facts.files())
                .singleElement()
                .satisfies(file -> assertThat(file.bytes()).isEqualTo(19));
        when(live.check(7, 55, 19))
                .thenReturn(Optional.of((account, team, channel) -> true))
                .thenReturn(Optional.empty());
        assertThat(discussion.current(7, 55, item)).isEmpty();
    }

    private static SlackThreadRows.Message turn(String stamp, @Nullable String details) {
        var message = mock(SlackThreadRows.Message.class);
        when(message.getStamp()).thenReturn(stamp);
        when(message.getAuthor()).thenReturn("U1");
        when(message.getText()).thenReturn("turn");
        when(message.getDetails()).thenReturn(details);
        return message;
    }

    private void allow() {
        allow(SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW);
    }

    private void allow(SourceUsePurpose purpose) {
        when(threads.threadId(item)).thenReturn(19L);
        when(source.supports(item)).thenReturn(true);
        when(live.check(7, 55, 19)).thenReturn(Optional.of((account, team, channel) -> channel.equals("C1")));
        when(teams.findUse(7, 21)).thenReturn(messageUse(connection));
        when(threads.findConsentedCandidateRow(7, 19)).thenReturn(Optional.of(thread));
        when(thread.getSlackTeamId()).thenReturn("T1");
        when(thread.getSlackChannelId()).thenReturn("C1");
        when(thread.getSlackThreadTs()).thenReturn(ROOT);
        when(thread.getConnectionId()).thenReturn(21L);
        when(thread.getConsentId()).thenReturn(UUID.randomUUID());
        when(thread.getIngestAfter()).thenReturn(Instant.EPOCH);
        when(source.permits(item, purpose)).thenReturn(true);
        when(messages.fitsEvidenceWindow(7, "T1", "C1", ROOT)).thenReturn(true);
        when(threads.whole(7, 21, "T1", List.of(19L))).thenReturn(List.of(19L));
    }

    @Test
    void shouldRequirePersonalAuthorityBeforeCallingSlack() {
        assertThat(discussion.authorize(new SourceOperations.Access(7, 0, "review", "1", 1, "OPERATIONAL"), item, "v"))
                .isEmpty();
        assertThat(discussion.authorize(new SourceOperations.Access(7, 0, "review", "1", 1, "PERSONAL"), item, "v"))
                .isEmpty();
        assertThat(discussion.authorize(new SourceOperations.Access(7, 55, "case", "1", 1, "PERSONAL"), item, "v"))
                .isEmpty();
        verifyNoInteractions(live, messages, projector);
    }

    @Test
    void shouldChangeProofAfterResumeAndRefuseAReaderWhoLeft() {
        allow();
        when(providers.findServerId("SLACK", "https://slack.com")).thenReturn(Optional.of(3L));
        when(thread.getLastTs()).thenReturn(REPLY);
        var payload = json.createObjectNode().put("truncated", false);
        var message = payload.putArray("messages")
                .addObject()
                .put("ts", REPLY)
                .put("author", "U1")
                .put("accountId", "56")
                .put("text", "reply");
        when(projector.threadPayload(7, "T1", "C1", ROOT)).thenReturn(payload);
        var version =
                ThreadEvents.version(json.writeValueAsBytes(payload), REPLY).value();
        var first = discussion.authorize(access, item, version).orElseThrow();
        var saved = new SourceOperations.Access(7, 55, "case", "1", 1, "OPERATIONAL");
        assertThat(discussion.authorize(saved, item, version)).isEmpty();
        when(source.permits(item, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW)).thenReturn(true);
        assertThat(discussion.authorize(saved, item, version).orElseThrow().dependencies())
                .isEqualTo(first.dependencies());
        // A trial on the live thread reads it as the admin who started it.
        when(source.permits(item, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW)).thenReturn(true);
        var trial = new SourceOperations.Access(7, 55, "run", "1", 1, "OPERATIONAL");
        assertThat(discussion.authorize(trial, item, version).orElseThrow().dependencies())
                .isEqualTo(first.dependencies());
        var standing = discussion.standing(saved, item).orElseThrow();
        assertThat(first.dependencies())
                .contains(
                        SlackDependencies.message(7, "T1", "C1", REPLY),
                        SlackDependencies.author(7, "T1", "U1"),
                        SourceDependencies.writer(new PersonIdentity(3, "U1", "T1")),
                        SlackDependencies.account(7, "T1", 56));
        assertThat(first.accounts()).containsExactly(55L, 56L);
        when(messages.fitsEvidenceWindow(7, "T1", "C1", ROOT)).thenReturn(false);
        assertThat(discussion.authorize(access, item, version))
                .as("a part of a long thread is no evidence of the whole")
                .isEmpty();
        when(messages.fitsEvidenceWindow(7, "T1", "C1", ROOT)).thenReturn(true);
        when(thread.getIngestAfter()).thenReturn(Instant.ofEpochSecond(2));
        assertThat(discussion.authorize(access, item, version).orElseThrow().dependencies())
                .isNotEqualTo(first.dependencies());
        var renewed = discussion.standing(saved, item).orElseThrow();
        assertThat(renewed.key()).isNotEqualTo(standing.key());
        message.put("text", "changed");
        assertThat(discussion.authorize(access, item, version)).isEmpty();
        assertThat(discussion.standing(saved, item)).contains(renewed);
        when(live.check(7, 55, 19)).thenReturn(Optional.empty());
        assertThat(discussion.authorize(access, item, version)).isEmpty();
        assertThat(discussion.standing(saved, item)).isEmpty();
    }

    /** An opt-out finds the reviews that read a message by its author, who can have no account here. */
    @Test
    void shouldNameAnAuthorWithoutAnAccountAsASourceOfTheReview() {
        allow();
        when(providers.findServerId("SLACK", "https://slack.com")).thenReturn(Optional.of(3L));
        when(thread.getLastTs()).thenReturn(REPLY);
        var payload = json.createObjectNode().put("truncated", false);
        var turns = payload.putArray("messages");
        turns.addObject()
                .put("ts", ROOT)
                .put("author", "U1")
                .put("accountId", "56")
                .put("text", "question");
        turns.addObject().put("ts", REPLY).put("author", "U2").put("text", "reply");
        when(projector.threadPayload(7, "T1", "C1", ROOT)).thenReturn(payload);
        var version =
                ThreadEvents.version(json.writeValueAsBytes(payload), REPLY).value();

        var proof = discussion.authorize(access, item, version).orElseThrow();

        assertThat(proof.dependencies())
                .contains(
                        SlackDependencies.author(7, "T1", "U2"),
                        SourceDependencies.writer(new PersonIdentity(3, "U2", "T1")));
        assertThat(proof.accounts()).containsExactly(55L, 56L);
    }

    @Test
    void shouldCheckAnOlderPinnedQuoteAndRefuseItAfterAccessChanges() {
        allow();
        String root = "1700000000.000001";
        when(thread.getSlackThreadTs()).thenReturn(root);
        when(thread.getLastTs()).thenReturn(root);
        when(messages.fitsEvidenceWindow(7, "T1", "C1", root)).thenReturn(true);
        var payload = json.createObjectNode().put("truncated", false);
        payload.putArray("messages")
                .addObject()
                .put("ts", root)
                .put("author", "U1")
                .put("text", "decision");
        when(projector.threadPayload(7, "T1", "C1", root)).thenReturn(payload);
        var pinned = ItemFixtures.snapshot(item, Map.of())
                .integration(connection)
                .version(ThreadEvents.version(json.writeValueAsBytes(payload), root))
                .build();
        when(live.confirm(ArgumentMatchers.any(), ArgumentMatchers.eq("C1"), ArgumentMatchers.any()))
                .thenReturn(Map.of())
                .thenReturn(Map.of(root, new SlackMessageDetails(Map.of(), Map.of())));
        assertThat(discussion.open(access, pinned)).isEmpty();
        assertThat(discussion.open(access, pinned)).isPresent();
        when(live.check(7, 55, 19))
                .thenReturn(Optional.of((account, team, channel) -> true))
                .thenReturn(Optional.empty());
        assertThat(discussion.open(access, pinned)).isEmpty();
    }

    @Test
    void shouldKeepExactReplyAndOmitAHiddenRootOnlyAtThePinnedVersion() {
        allow();
        when(thread.getLastTs()).thenReturn(REPLY);
        var payload = json.createObjectNode().put("truncated", false);
        var turns = payload.putArray("messages");
        turns.addObject().put("text", "omitted");
        var reply = turns.addObject()
                .put("ts", REPLY)
                .put("author", "U1")
                .put("text", "  yes\n")
                .put("edited", true);
        when(projector.threadPayload(7, "T1", "C1", ROOT)).thenReturn(payload);
        var pinned = ItemFixtures.snapshot(item, Map.of())
                .integration(connection)
                .version(ThreadEvents.version(json.writeValueAsBytes(payload), REPLY))
                .build();
        var message = discussion.open(access, pinned).orElseThrow().messages().getFirst();
        assertThat(message.reply()).isTrue();
        assertThat(message.edited()).isTrue();
        assertThat(message.sentAt()).isEqualTo(Instant.ofEpochSecond(1790000000, 2000));
        assertThat(discussion.read(access, pinned)).isEmpty();
        when(providers.findServerId("SLACK", "https://slack.com")).thenReturn(Optional.of(3L));
        var section = discussion.read(access, pinned).getFirst();
        assertThat(section.status()).isEqualTo("partial");
        assertThat(section.omissions()).isNotEmpty();
        assertThat(section.entries()).singleElement().satisfies(entry -> {
            assertThat(entry.text()).isEqualTo("  yes\n");
            assertThat(entry.author()).isEqualTo("U1");
            assertThat(entry.writers()).containsExactly(new PersonIdentity(3, "U1", "T1"));
            assertThat(entry.path()).isEqualTo("item/messages/" + REPLY + ".txt");
        });
        // Evidence is the whole thread or nothing, so a thread that is too long gives none.
        when(messages.fitsEvidenceWindow(7, "T1", "C1", ROOT)).thenReturn(false);
        assertThat(discussion.open(access, pinned)).isEmpty();
        assertThat(discussion.read(access, pinned)).isEmpty();
        when(messages.fitsEvidenceWindow(7, "T1", "C1", ROOT)).thenReturn(true);
        assertThat(discussion.open(access, pinned)).isPresent();
        reply.put("text", "changed");
        assertThat(discussion.read(access, pinned)).isEmpty();
    }
}
