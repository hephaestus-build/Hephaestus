package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.capture;

import static de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures.TOKEN_REFUSED;
import static de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures.messageUse;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.ai.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.ai.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackThread;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.thread.SlackThreadProjector;
import de.tum.cit.aet.hephaestus.practices.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.reviews.context.JobFolderIndexBuilder;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.ItemFixtures;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadItemDescriptor;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadProjection;
import de.tum.cit.aet.hephaestus.work.context.PreparedEvidence;
import de.tum.cit.aet.hephaestus.work.evidence.ReviewDescriptors;
import de.tum.cit.aet.hephaestus.work.evidence.SourceAbsenceReason;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCompleteness;
import de.tum.cit.aet.hephaestus.work.evidence.SourceContentState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceContractVersion;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureRequest;
import de.tum.cit.aet.hephaestus.work.evidence.capture.LeftOutWords;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmCaptureFixtures;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class ThreadCaptureSourceTest extends BaseUnitTest {

    private static final String THREAD_TS = "1700000000.000000";

    private final JsonMapper mapper = JsonMapper.builder().build();
    private final SlackThreadRepository threads = mock(SlackThreadRepository.class);
    private final SlackThreadProjector projection = mock(SlackThreadProjector.class);
    private final MessageTeams connections = mock(MessageTeams.class);
    private final SlackThread thread = new SlackThread();

    ThreadCaptureSourceTest() {
        when(threads.threadId(new ItemRef(7L, 41L, ThreadEvents.THREAD, 21L))).thenReturn(19L);
        var connection = new WorkspaceConnectionRef(IntegrationKind.SLACK, 7L, "T1", 21L);
        when(connections.findUse(7L, 21L)).thenReturn(messageUse(connection));
        thread.setSlackTeamId("T1");
        thread.setConnectionId(21L);
        thread.setWorkspaceId(7L);
        thread.setSlackChannelId("C1");
        thread.setSlackThreadTs(THREAD_TS);
        when(threads.findByWorkspaceIdAndId(7L, 19L)).thenReturn(Optional.of(thread));
        var candidate = mock(SlackThreadRepository.SettledCandidateRow.class);
        when(candidate.getSlackTeamId()).thenReturn("T1");
        when(candidate.getConnectionId()).thenReturn(21L);
        when(threads.findConsentedCandidateRow(7L, 19L)).thenReturn(Optional.of(candidate));
    }

    @Test
    void shouldNotReadThePinnedThreadThroughAnotherConnectionToTheSameTeam() {
        when(connections.findUse(7L, 21L))
                .thenReturn(messageUse(new WorkspaceConnectionRef(IntegrationKind.SLACK, 7L, "T1", 22L)));
        var request = new CaptureRequest(
                UUID.randomUUID(), UUID.randomUUID(), 1, Set.of(ThreadCaptureSource.SOURCE), "3.5.0", 3);
        var captured = captureSource().capture(snapshot(new ItemVersion("frozen", null)), request);
        assertThat(captured.files()).isEmpty();
        assertThat(captured.citableTexts()).isEmpty();
        assertThat(captured.stateOverrides())
                .containsEntry(
                        ThreadCaptureSource.SOURCE,
                        new SourceCaptureState.Unavailable(SourceAbsenceReason.NO_PROVIDER));
    }

    /** The connection of the pin is not gone: the token can be accepted again, so the capture fails as a wait. */
    @ParameterizedTest(name = "the refusal arrives while the thread is read: {0}")
    @ValueSource(booleans = {false, true})
    void shouldFailTheCaptureAsNotReadyWhenSlackRefusesTheTokenAfterThePin(boolean during) {
        var active = messageUse(new WorkspaceConnectionRef(IntegrationKind.SLACK, 7L, "T1", 21L));
        when(connections.findUse(7L, 21L))
                .thenReturn(during ? active : TOKEN_REFUSED)
                .thenReturn(TOKEN_REFUSED);
        thread.setLastTs(THREAD_TS);
        var payload = mapper.createObjectNode().put("channel", "C1");
        when(projection.threadReadability(7L, "T1", "C1", THREAD_TS))
                .thenReturn(ThreadProjection.ThreadReadability.READABLE);
        when(projection.threadPayload(7L, "T1", "C1", THREAD_TS)).thenReturn(payload);
        var pinned = snapshot(ThreadEvents.version(mapper.writeValueAsBytes(payload), THREAD_TS));
        var request = new CaptureRequest(
                UUID.randomUUID(), UUID.randomUUID(), 1, Set.of(ThreadCaptureSource.SOURCE), "3.5.0", 3);

        assertThatThrownBy(() -> captureSource().capture(pinned, request))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        refused -> assertThat(refused.code()).isEqualTo(ItemCaptureCode.SOURCE_NOT_READY));
    }

    @Test
    void shouldNotReadAChannelThatNowBelongsToAnotherTeam() {
        var candidate = mock(SlackThreadRepository.SettledCandidateRow.class);
        when(candidate.getSlackTeamId()).thenReturn("T2");
        when(threads.findConsentedCandidateRow(7L, 19L)).thenReturn(Optional.of(candidate));
        var request = new CaptureRequest(
                UUID.randomUUID(), UUID.randomUUID(), 1, Set.of(ThreadCaptureSource.SOURCE), "3.5.0", 3);
        var captured = captureSource().capture(snapshot(new ItemVersion("frozen", null)), request);
        assertThat(captured.files()).isEmpty();
        verifyNoInteractions(projection);
    }

    @Test
    void shouldDiscardThePayloadWhenTheConnectionChangesDuringCapture() {
        when(connections.findUse(7L, 21L))
                .thenReturn(messageUse(new WorkspaceConnectionRef(IntegrationKind.SLACK, 7L, "T1", 21L)))
                .thenReturn(messageUse(new WorkspaceConnectionRef(IntegrationKind.SLACK, 7L, "T1", 22L)));
        thread.setLastTs(THREAD_TS);
        var payload = mapper.createObjectNode().put("channel", "C1");
        when(projection.threadReadability(7L, "T1", "C1", THREAD_TS))
                .thenReturn(ThreadProjection.ThreadReadability.READABLE);
        when(projection.threadPayload(7L, "T1", "C1", THREAD_TS)).thenReturn(payload);
        var request = new CaptureRequest(
                UUID.randomUUID(), UUID.randomUUID(), 1, Set.of(ThreadCaptureSource.SOURCE), "3.5.0", 3);
        var captured = captureSource()
                .capture(snapshot(ThreadEvents.version(mapper.writeValueAsBytes(payload), THREAD_TS)), request);
        assertThat(captured.files()).isEmpty();
        assertThat(captured.citableTexts()).isEmpty();
        assertThat(captured.stateOverrides())
                .containsEntry(
                        ThreadCaptureSource.SOURCE,
                        new SourceCaptureState.Unavailable(SourceAbsenceReason.NO_PROVIDER));
    }

    @Test
    void shouldWithholdSourceBytesWhenChannelConsentIsPausedAfterPinning() {
        when(projection.threadReadability(7L, "T1", "C1", THREAD_TS))
                .thenReturn(ThreadProjection.ThreadReadability.CONSENT_NOT_ACTIVE);
        var request = new CaptureRequest(
                UUID.randomUUID(), UUID.randomUUID(), 1, Set.of(ThreadCaptureSource.SOURCE), "3.5.0", 3);
        var captured = captureSource().capture(snapshot(new ItemVersion("frozen", null)), request);
        assertThat(captured.files()).isEmpty();
        assertThat(captured.citableTexts()).isEmpty();
        assertThat(captured.completeness()).isEmpty();
        assertThat(captured.stateOverrides())
                .containsEntry(
                        ThreadCaptureSource.SOURCE,
                        new SourceCaptureState.Redacted(SourceAbsenceReason.CONSENT_NOT_ACTIVE));
    }

    @Test
    void shouldNameAnErasedThreadInsteadOfItsConsentWhenItEmptiesAfterPinning() {
        when(threads.findConsentedCandidateRow(7L, 19L)).thenReturn(Optional.empty());
        when(projection.threadReadability(7L, "T1", "C1", THREAD_TS))
                .thenReturn(ThreadProjection.ThreadReadability.NOT_FOUND);

        var request = new CaptureRequest(
                UUID.randomUUID(), UUID.randomUUID(), 1, Set.of(ThreadCaptureSource.SOURCE), "3.5.0", 3);
        var captured = captureSource().capture(snapshot(new ItemVersion("frozen", null)), request);
        assertThat(captured.files()).isEmpty();
        assertThat(captured.stateOverrides())
                .containsEntry(
                        ThreadCaptureSource.SOURCE, new SourceCaptureState.Unavailable(SourceAbsenceReason.NOT_FOUND));
    }

    @Test
    void shouldCaptureNoBytesAndNameTheErasureWhenARestoreErasedATurnsWords() {
        when(projection.threadReadability(7L, "T1", "C1", THREAD_TS))
                .thenReturn(ThreadProjection.ThreadReadability.WORDS_ERASED);
        var request = new CaptureRequest(
                UUID.randomUUID(), UUID.randomUUID(), 1, Set.of(ThreadCaptureSource.SOURCE), "3.5.0", 3);
        var captured = captureSource().capture(snapshot(new ItemVersion("frozen", null)), request);
        assertThat(captured.files()).isEmpty();
        assertThat(captured.citableTexts()).isEmpty();
        assertThat(captured.stateOverrides())
                .containsEntry(
                        ThreadCaptureSource.SOURCE,
                        new SourceCaptureState.Unavailable(SourceAbsenceReason.WORDS_ERASED));
    }

    @Test
    void shouldNameEachCauseOfAPartialThreadSoThatLeftOutWordsHideNoOtherGap() {
        var payload = mapper.createObjectNode().put("channel", "C1").put("threadTs", THREAD_TS);
        payload.putArray("messages").addObject().put("text", LeftOutWords.MARKER);
        payload.put("messageCount", 1).put("truncated", true);
        thread.setLastTs(THREAD_TS);
        when(projection.threadReadability(7L, "T1", "C1", THREAD_TS))
                .thenReturn(ThreadProjection.ThreadReadability.READABLE);
        when(projection.threadPayload(7L, "T1", "C1", THREAD_TS)).thenReturn(payload);
        var request = new CaptureRequest(
                UUID.randomUUID(),
                UUID.randomUUID(),
                1,
                Set.of(ThreadCaptureSource.SOURCE),
                SourceContractVersion.VERSION,
                3);

        var captured = captureSource()
                .capture(snapshot(ThreadEvents.version(mapper.writeValueAsBytes(payload), THREAD_TS)), request);

        assertThat(captured.captureLimitations())
                .containsEntry(
                        ThreadCaptureSource.SOURCE,
                        List.of(ThreadItemDescriptor.THREAD_NOT_STORED_WHOLE, LeftOutWords.LIMITATION));
        assertThat(captured.stateFor(ThreadCaptureSource.SOURCE, Instant.now()))
                .isInstanceOfSatisfying(
                        SourceCaptureState.Available.class,
                        state -> assertThat(state.readsAsComplete()).isFalse());
    }

    @Test
    void shouldGiveEachBundledChatPracticeTheWholeThreadItReads() {
        String question =
                "How do I run the migrations locally? I tried ./gradlew update and it stops at a missing driver.";
        var payload = mapper.createObjectNode().put("channel", "C1").put("threadTs", THREAD_TS);
        payload.putArray("messages")
                .addObject()
                .put("ts", THREAD_TS)
                .put("author", "U1")
                .put("text", question);
        payload.put("messageCount", 1).put("truncated", false);
        thread.setLastTs(THREAD_TS);
        when(projection.threadReadability(7L, "T1", "C1", THREAD_TS))
                .thenReturn(ThreadProjection.ThreadReadability.READABLE);
        when(projection.threadPayload(7L, "T1", "C1", THREAD_TS)).thenReturn(payload);
        var pinned = snapshot(ThreadEvents.version(mapper.writeValueAsBytes(payload), THREAD_TS));

        var chatPractices = ScmCaptureFixtures.bundledPractices().entrySet().stream()
                .filter(entry -> entry.getValue().kind().matches(ThreadEvents.THREAD))
                .toList();

        assertThat(chatPractices)
                .extracting(Map.Entry::getKey)
                .containsExactlyInAnyOrder(
                        "asks-answerable-questions",
                        "gives-actionable-answers",
                        "posts-clear-status-and-blocker-updates");
        var exporter = new JobFolderIndexBuilder(ReviewDescriptors.all(), mapper, Clock.systemUTC());
        for (var entry : chatPractices) {
            var reads = entry.getValue().definition().reads().sources();
            assertThat(reads).as(entry.getKey()).anySatisfy(read -> {
                assertThat(read.source()).isEqualTo(ThreadCaptureSource.SOURCE);
                assertThat(read.need()).isEqualTo(ReadNeed.COMPLETE);
            });
            Set<SourceKind> selected = reads.stream().map(read -> read.source()).collect(Collectors.toSet());
            var captured = captureSource()
                    .capture(pinned, new CaptureRequest(UUID.randomUUID(), UUID.randomUUID(), 1, selected, "3.5.0", 3));

            var record = mapper.readTree(Objects.requireNonNull(captured.files().get(ThreadCaptureSource.OUTPUT_KEY)));
            assertThat(record.path("messages"))
                    .as(entry.getKey())
                    .singleElement()
                    .satisfies(message ->
                            assertThat(message.path("text").asString()).isEqualTo(question));
            assertThat(captured.completeness())
                    .as(entry.getKey())
                    .containsEntry(ThreadCaptureSource.SOURCE, SourceCompleteness.COMPLETE);
            assertThat(captured.contentStates())
                    .as(entry.getKey())
                    .containsEntry(ThreadCaptureSource.SOURCE, SourceContentState.NON_EMPTY);

            // The thread is the practice's only read, so this capture is the one preparation exports under it.
            assertThat(selected).as(entry.getKey()).containsExactly(ThreadCaptureSource.SOURCE);
            try (var prepared = exporter.build(pinned.item().kind(), Map.of(ThreadCaptureSource.SOURCE, captured))) {
                JsonNode exported =
                        mapper.readTree(Objects.requireNonNull(prepared.files().get(ThreadCaptureSource.OUTPUT_KEY)));
                assertThat(exported.path("messages"))
                        .as(entry.getKey())
                        .singleElement()
                        .satisfies(message -> {
                            assertThat(message.path("author").asString()).isEqualTo("U1");
                            assertThat(message.path("text").asString()).isEqualTo(question);
                        });
                assertExported(
                        mapper,
                        prepared,
                        pinned.item().kind(),
                        ThreadCaptureSource.SOURCE,
                        ThreadCaptureSource.OUTPUT_KEY,
                        "context/conversation_thread.json#/messages/0/text",
                        question);
            }
        }
    }

    /** Reads the exported manifest back and binds one source's file and quoted words to their staged bytes. */
    private static void assertExported(
            JsonMapper mapper,
            PreparedEvidence prepared,
            ItemKind item,
            SourceKind source,
            String file,
            String citation,
            String words) {
        JsonNode manifest =
                mapper.readTree(Objects.requireNonNull(prepared.files().get(SandboxLayout.MANIFEST_PATH)));
        assertThat(manifest.path("itemKind").asString()).isEqualTo(item.value());
        assertThat(manifest.path("sources")).singleElement().satisfies(captured -> {
            assertThat(captured.path("kind").asString()).isEqualTo(source.value());
            assertThat(captured.path("state").path("availability").asString()).isEqualTo("AVAILABLE");
            assertThat(captured.path("state").path("completeness").asString()).isEqualTo("COMPLETE");
            assertThat(captured.path("state").path("content").asString()).isEqualTo("NON_EMPTY");
        });
        byte[] exported = Objects.requireNonNull(prepared.files().get(file));
        assertThat(manifest.path("files")).anySatisfy(entry -> {
            assertThat(entry.path("kind").asString()).isEqualTo(source.value());
            assertThat(entry.path("file").path("path").asString()).isEqualTo(file);
            assertThat(entry.path("file").path("sha256").asString()).isEqualTo(ProvenanceDigest.sha256Hex(exported));
        });
        assertThat(manifest.path("citableTexts")).anySatisfy(text -> {
            assertThat(text.path("source").asString()).isEqualTo(source.value());
            assertThat(text.path("path").asString()).isEqualTo(citation);
            String staged = text.path("stagedPath").asString();
            assertThat(prepared.files()).containsKey(staged);
            byte[] quoted = Objects.requireNonNull(prepared.files().get(staged));
            assertThat(new String(quoted, StandardCharsets.UTF_8)).isEqualTo(words);
            assertThat(text.path("sha256").asString()).isEqualTo(ProvenanceDigest.sha256Hex(quoted));
        });
    }

    private ThreadCaptureSource captureSource() {
        return new ThreadCaptureSource(mapper, projection, threads, connections);
    }

    private static ItemSnapshot snapshot(ItemVersion version) {
        var item = new ItemRef(7L, 41L, ThreadEvents.THREAD, 21L);
        return ItemFixtures.snapshot(item, Map.of())
                .version(version)
                .integration(new WorkspaceConnectionRef(IntegrationKind.SLACK, 7L, "T1", 21L))
                .label(ItemFixtures.label()
                        .itemId(41L)
                        .title("Thread")
                        .noun("thread")
                        .integration(IntegrationKind.SLACK)
                        .build())
                .build();
    }
}
