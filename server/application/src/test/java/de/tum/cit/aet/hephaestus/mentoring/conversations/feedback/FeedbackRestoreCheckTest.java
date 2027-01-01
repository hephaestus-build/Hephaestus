package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.commands.action.ActionCheck;
import de.tum.cit.aet.hephaestus.context.commands.action.CheckResult;
import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryMarkers;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.context.commands.spi.WorkCopyGenerations;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.delivery.FeedbackSendAdapter;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.node.JsonNodeFactory;

@Tag("unit")
class FeedbackRestoreCheckTest {
    private static final long WS = 10L;
    private static final long SUBJECT = 20L;
    private static final long OTHER = 21L;
    private static final long AUTHOR = 22L;
    private static final String TARGET = "github:123#4";
    private static final String KEY = "own-key";
    private final UUID feedbackId = UUID.randomUUID();
    private final ActionCheck action = new ActionCheck(
            UUID.randomUUID(),
            WS,
            FeedbackSendAdapter.KIND,
            "feedback:" + feedbackId + ":1:POST",
            KEY,
            JsonNodeFactory.instance.objectNode(),
            null,
            null,
            Instant.EPOCH,
            false);
    private final FeedbackRestoreLookup lookup = mock(FeedbackRestoreLookup.class);
    private final DeliveryMarkers markers = workReader();
    private final DeliveryMarkers slackOnly = mock(DeliveryMarkers.class);
    private final WorkCopyGenerations generations = mock(WorkCopyGenerations.class);
    private final FeedbackRestoreWrites writes = mock(FeedbackRestoreWrites.class);
    private final FeedbackRestoreCheck restore =
            new FeedbackRestoreCheck(lookup, List.of(slackOnly, markers), Optional.of(generations), writes);

    @Test
    void shouldRaiseOnlyCandidateFloorsWhenTheTargetHasAFeedbackRowAndAnAuthorWithoutOne() {
        var result = read(List.of(
                marker(KEY, "summary", lane(WS, SUBJECT), 1, false),
                marker("other", "summary", lane(WS, OTHER), 3, false),
                marker("author", "summary", lane(WS, AUTHOR), 4, false),
                marker("outsider", "summary", lane(WS, 99L), 5, false),
                marker("other-workspace", "summary", lane(WS + 1, SUBJECT), 9, false)));
        assertThat(result.decision()).isInstanceOf(CheckResult.Found.class);
        var evidence = (FeedbackRestoreCheck.Evidence) result.data();
        assertThat(evidence.floors())
                .containsExactlyInAnyOrder(
                        new FeedbackRestoreCheck.Floor(SUBJECT, lane(WS, SUBJECT), 1),
                        new FeedbackRestoreCheck.Floor(OTHER, lane(WS, OTHER), 3),
                        new FeedbackRestoreCheck.Floor(AUTHOR, lane(WS, AUTHOR), 4));
        verifyNoInteractions(writes, generations);
    }

    @Test
    void shouldLetTheCheckOfAnEarlierCommentRunAfterTheRestore() {
        var check = new ActionCheck(
                action.id(),
                WS,
                FeedbackSendAdapter.KIND,
                action.idempotencyKey(),
                KEY,
                JsonNodeFactory.instance.objectNode().put(FeedbackSendQueue.CHECK_EARLIER_COMMENT, true),
                null,
                null,
                Instant.EPOCH,
                false);

        assertThat(restore.check(check)).isInstanceOf(CheckResult.Absent.class);
        verifyNoInteractions(lookup);
    }

    @Test
    void shouldFindTheCopyInItsStoredLaneAfterAClaimChangedTheAccount() {
        String unclaimedLane = lane(WS, 50L);
        stub(
                TARGET,
                List.of("summary"),
                new DeliveryMarkers.Complete(List.of(marker(KEY, "summary", unclaimedLane, 2, false))),
                unclaimedLane,
                Set.of(KEY),
                2,
                Set.of(),
                Map.of());

        var result = (CheckResult.WithFollowUp) restore.check(action);

        assertThat(result.decision()).isInstanceOf(CheckResult.Found.class);
        assertThat(((FeedbackRestoreCheck.Evidence) result.data()).floors())
                .containsExactly(new FeedbackRestoreCheck.Floor(SUBJECT, unclaimedLane, 2));
    }

    @Test
    void shouldProveOnlyTheEarlierWriteWhenAReconcilingCheckFindsItsStartedCopies() {
        var reconciling = new ActionCheck(
                action.id(),
                WS,
                FeedbackSendAdapter.KIND,
                action.idempotencyKey(),
                KEY,
                JsonNodeFactory.instance
                        .objectNode()
                        .put("reconciles", UUID.randomUUID().toString()),
                null,
                null,
                Instant.EPOCH,
                false);
        // The planned line note is not expected: a reconciling check reads only the started summary.
        when(lookup.snapshot(WS, feedbackId, KEY, true, null))
                .thenReturn(Optional.of(new FeedbackRestoreLookup.Snapshot(
                        work(TARGET),
                        feedbackId,
                        SUBJECT,
                        List.of(SUBJECT),
                        List.of("summary"),
                        List.of(),
                        List.of(),
                        lane(WS, SUBJECT),
                        Set.of(KEY),
                        1,
                        Set.of(),
                        Map.of())));
        when(markers.read(WS, work(TARGET)))
                .thenReturn(new DeliveryMarkers.Complete(List.of(marker(KEY, "summary", lane(WS, SUBJECT), 1, false))));

        assertThat(((CheckResult.WithFollowUp) restore.check(reconciling)).decision())
                .isEqualTo(new CheckResult.Found("ref-" + KEY, false));
    }

    @Test
    void shouldFindOneMultipartWriteWhenItsPartsShareAKey() {
        stub(
                List.of("summary", "line-1"),
                new DeliveryMarkers.Complete(List.of(
                        marker(KEY, "summary", lane(WS, SUBJECT), 1, false),
                        new DeliveryMarkers.Marker(
                                KEY, "line-ref", "thread", lane(WS, SUBJECT), 1, "line-1", null, List.of(), false))));
        assertThat(restore.check(action)).isInstanceOfSatisfying(CheckResult.WithFollowUp.class, result -> {
            assertThat(result.decision()).isInstanceOf(CheckResult.Found.class);
            assertThat(((FeedbackRestoreCheck.Evidence) result.data()).recovered())
                    .containsOnlyKeys("summary", "line-1");
        });
    }

    @Test
    void shouldLeaveTheActionUnprovableWhenOneKeyAndPartNameTwoWrites() {
        stub(
                List.of("summary"),
                new DeliveryMarkers.Complete(List.of(
                        marker(KEY, "summary", lane(WS, SUBJECT), 1, false),
                        new DeliveryMarkers.Marker(
                                KEY, "second-ref", null, lane(WS, SUBJECT), 1, "summary", null, List.of(), false))));
        assertThat(restore.check(action)).isEqualTo(new CheckResult.Unprovable("duplicate-key"));
    }

    @Test
    void shouldCountADraftForTheFloorAndKeepItOutOfTheFoundParts() {
        var result = read(List.of(marker(KEY, "summary", lane(WS, SUBJECT), 8, true)));
        assertThat(result.decision()).isInstanceOf(CheckResult.Absent.class);
        var evidence = (FeedbackRestoreCheck.Evidence) result.data();
        assertThat(evidence.floors()).containsExactly(new FeedbackRestoreCheck.Floor(SUBJECT, lane(WS, SUBJECT), 8));
        assertThat(evidence.recovered()).isEmpty();
        assertThat(evidence.adoption()).isNull();
    }

    @Test
    void shouldLocateAnUnstartedPartByLaneWhenAnotherPartProvesTheOwnKey() {
        var summary = marker(KEY, "summary", lane(WS, SUBJECT), 1, false);
        var note = new DeliveryMarkers.Marker(
                "edit-key", "note-ref", "discussion-ref", lane(WS, SUBJECT), 2, "line-1", null, List.of(), false);
        stub(List.of("summary", "line-1"), new DeliveryMarkers.Complete(List.of(summary, note)));
        var result = (CheckResult.WithFollowUp) restore.check(action);

        assertThat(result.decision()).isInstanceOf(CheckResult.Located.class);
        var evidence = (FeedbackRestoreCheck.Evidence) result.data();
        assertThat(evidence.recovered()).containsExactly(Map.entry("summary", summary));
        assertThat(Objects.requireNonNull(evidence.adoption()).parts())
                .containsExactly(
                        new WorkCopyGenerations.FoundPart("line-1", "note-ref", "discussion-ref", "edit-key", 2, null));
    }

    @Test
    void shouldLeaveAStartedNoteUnconfirmedWhenItsKeyMatchesAtAnotherGeneration() {
        var lane = lane(WS, SUBJECT);
        var summary = marker(KEY, "summary", lane, 1, false);
        var note = marker(KEY, "line-1", lane, 2, false);
        var started = new FeedbackRestoreLookup.StartedPart(new DeliveryKeys.WorkMarker(lane, 1, KEY, "line-1"), null);
        stub(
                TARGET,
                List.of("summary", "line-1"),
                new DeliveryMarkers.Complete(List.of(summary, note)),
                Set.of(KEY),
                1,
                Set.of(),
                Map.of("line-1", started));

        var result = (CheckResult.WithFollowUp) restore.check(action);

        assertThat(result.decision()).isInstanceOf(CheckResult.Absent.class);
        assertThat(((FeedbackRestoreCheck.Evidence) result.data()).recovered()).containsOnlyKeys("summary");
    }

    /** An earlier feedback's copy in the same lane is never this copy's lost post (#6333 review). */
    @Test
    void shouldNotTakeAnEarlierGenerationOfTheLaneAsThisCopysPost() {
        var earlier = marker("earlier-key", "summary", lane(WS, SUBJECT), 1, false);
        stub(TARGET, List.of("summary"), new DeliveryMarkers.Complete(List.of(earlier)), Set.of(KEY), 2);
        var result = (CheckResult.WithFollowUp) restore.check(action);

        assertThat(result.decision()).isInstanceOf(CheckResult.Absent.class);
        var evidence = (FeedbackRestoreCheck.Evidence) result.data();
        assertThat(evidence.adoption()).isNull();
        assertThat(evidence.recovered()).isEmpty();
    }

    @Test
    void shouldRecoverOnlyTheOwnPartsWhenAnEarlierGenerationHoldsAMissingPart() {
        var summary = marker(KEY, "summary", lane(WS, SUBJECT), 2, false);
        var earlierNote = new DeliveryMarkers.Marker(
                "earlier-key", "note-ref", "discussion-ref", lane(WS, SUBJECT), 1, "line-1", null, List.of(), false);
        stub(
                TARGET,
                List.of("summary", "line-1"),
                new DeliveryMarkers.Complete(List.of(summary, earlierNote)),
                Set.of(KEY),
                2);
        var result = (CheckResult.WithFollowUp) restore.check(action);

        assertThat(result.decision()).isInstanceOf(CheckResult.Absent.class);
        assertThat(((FeedbackRestoreCheck.Evidence) result.data()).recovered()).containsOnlyKeys("summary");
    }

    /** A later feedback's copy at a higher generation is that feedback's, never this copy's lost post (#6333 review). */
    @Test
    void shouldNotTakeALaterFeedbacksCopyAsThisCopysPost() {
        var later = marker("later-key", "summary", lane(WS, SUBJECT), 3, false);
        stub(
                TARGET,
                List.of("summary"),
                new DeliveryMarkers.Complete(List.of(later)),
                Set.of(KEY),
                2,
                Set.of("later-key"));
        var result = (CheckResult.WithFollowUp) restore.check(action);

        assertThat(result.decision()).isInstanceOf(CheckResult.Absent.class);
        var evidence = (FeedbackRestoreCheck.Evidence) result.data();
        assertThat(evidence.adoption()).isNull();
        assertThat(evidence.recovered()).isEmpty();
        assertThat(evidence.floors()).contains(new FeedbackRestoreCheck.Floor(SUBJECT, lane(WS, SUBJECT), 3));
    }

    @Test
    void shouldRecoverOnlyTheOwnPartsWhenALaterFeedbackHoldsAMissingPart() {
        var summary = marker(KEY, "summary", lane(WS, SUBJECT), 2, false);
        var laterNote = new DeliveryMarkers.Marker(
                "later-key", "note-ref", "discussion-ref", lane(WS, SUBJECT), 3, "line-1", null, List.of(), false);
        stub(
                TARGET,
                List.of("summary", "line-1"),
                new DeliveryMarkers.Complete(List.of(summary, laterNote)),
                Set.of(KEY),
                2,
                Set.of("later-key"));
        var result = (CheckResult.WithFollowUp) restore.check(action);

        assertThat(result.decision()).isInstanceOf(CheckResult.Absent.class);
        assertThat(((FeedbackRestoreCheck.Evidence) result.data()).recovered()).containsOnlyKeys("summary");
    }

    @Test
    void shouldAdoptNothingForACopyWithoutAStoredGeneration() {
        var other = marker("unknown-key", "summary", lane(WS, SUBJECT), 4, false);
        stub(TARGET, List.of("summary"), new DeliveryMarkers.Complete(List.of(other)), Set.of(KEY), 0);
        var result = (CheckResult.WithFollowUp) restore.check(action);

        assertThat(result.decision()).isInstanceOf(CheckResult.Absent.class);
        assertThat(((FeedbackRestoreCheck.Evidence) result.data()).adoption()).isNull();
    }

    /** A newer draft raises the lane above the lost post: the found part keeps the generation of its own marker. */
    @Test
    void shouldAdoptAPostedCopyAtItsOwnGenerationBelowANewerDraft() {
        var posted = marker("lost-key", "summary", lane(WS, SUBJECT), 5, false);
        var draft = marker("draft-key", "summary", lane(WS, SUBJECT), 6, true);
        stub(TARGET, List.of("summary"), new DeliveryMarkers.Complete(List.of(posted, draft)));
        var result = (CheckResult.WithFollowUp) restore.check(action);

        assertThat(result.decision()).isInstanceOf(CheckResult.Located.class);
        var adoption = Objects.requireNonNull(((FeedbackRestoreCheck.Evidence) result.data()).adoption());
        assertThat(adoption.generation()).isEqualTo(6);
        assertThat(adoption.parts())
                .containsExactly(
                        new WorkCopyGenerations.FoundPart("summary", "ref-lost-key", null, "lost-key", 5, null));
    }

    /** A readback send has its own action key; its copies carry the key of the send that wrote them. */
    @Test
    void shouldFindTheCopiesByTheKeyInTheirStoredMarkers() {
        var summary = marker("stored-key", "summary", lane(WS, SUBJECT), 1, false);
        stub(TARGET, List.of("summary"), new DeliveryMarkers.Complete(List.of(summary)), Set.of(KEY, "stored-key"), 1);

        assertThat(((CheckResult.WithFollowUp) restore.check(action)).decision())
                .isInstanceOf(CheckResult.Found.class);
    }

    @Test
    void shouldLeaveAnIncompleteReadUnknownWithoutFollowUpData() {
        stub(List.of("summary"), new DeliveryMarkers.Incomplete("page unavailable"));
        assertThat(restore.check(action)).isEqualTo(new CheckResult.Unknown());
        verifyNoInteractions(writes, generations);
    }

    @Test
    void shouldReadTheWorkWithTheReaderThatReadsWorkItemsBesideAnotherProvidersReader() {
        var result = read(List.of(marker(KEY, "summary", lane(WS, SUBJECT), 1, false)));
        assertThat(result.decision()).isInstanceOf(CheckResult.Found.class);
        verify(slackOnly, never()).read(anyLong(), any());
    }

    @Test
    void shouldRefuseToStartWhenTwoReadersClaimWorkItems() {
        assertThatThrownBy(() -> new FeedbackRestoreCheck(
                        lookup, List.of(markers, workReader()), Optional.of(generations), writes))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("WorkItem");
    }

    @Test
    void shouldLeaveTheActionUnknownWhenNoReaderReadsWorkItems() {
        stub(List.of("summary"), new DeliveryMarkers.Complete(List.of()));
        var withoutWorkReader = new FeedbackRestoreCheck(lookup, List.of(slackOnly), Optional.of(generations), writes);
        assertThat(withoutWorkReader.check(action)).isEqualTo(new CheckResult.Unknown());
        verify(slackOnly, never()).read(anyLong(), any());
        verifyNoInteractions(writes, generations);
    }

    @ParameterizedTest
    @CsvSource({"github:123#4,line-1", "github:123#4,file-1", "gitlab:123!4,line-1", "gitlab:123!4,file-1"})
    void shouldLeaveAdoptionUnknownWhenAnAnchoredPartLacksItsThread(String target, String part) {
        String lane = DeliveryKeys.copyLane(WS, target, SUBJECT, "package");
        stub(
                target,
                List.of("summary", part),
                new DeliveryMarkers.Complete(List.of(
                        marker("lost-key", "summary", lane, 2, false),
                        new DeliveryMarkers.Marker(
                                "lost-key", "note-ref", null, lane, 2, part, null, List.of(), false))));

        assertThat(restore.check(action)).isEqualTo(new CheckResult.Unknown());
        verifyNoInteractions(writes, generations);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldRequireThePackageMarkerForAGitHubReviewWithOnlyNotes(boolean submitted) {
        String lane = lane(WS, SUBJECT);
        var note = FeedbackCopy.builder()
                .kind(FeedbackCopyKind.LINE_NOTE)
                .state(FeedbackCopyState.PLANNED)
                .position(1)
                .build();
        var expected = FeedbackRestoreLookup.expectedParts(TARGET, List.of(note), KEY, false);
        assertThat(expected).containsExactly("line-1", "package");
        assertThat(FeedbackRestoreLookup.expectedParts("gitlab:123!4", List.of(note), KEY, false))
                .containsExactly("line-1");
        var read = new ArrayList<DeliveryMarkers.Marker>();
        read.add(new DeliveryMarkers.Marker(KEY, "note-ref", "thread", lane, 1, "line-1", null, List.of(), false));
        if (submitted) read.add(marker(KEY, "package", lane, 1, false));
        stub(expected, new DeliveryMarkers.Complete(read));

        var result = (CheckResult.WithFollowUp) restore.check(action);

        assertThat(result.decision())
                .isEqualTo(submitted ? new CheckResult.Found("ref-" + KEY) : new CheckResult.Absent());
    }

    @Test
    void shouldKeepTheStoredPartNameWhenALineFallsBackToAFile() {
        var key = DeliveryKeys.key(DeliveryKeys.Kind.WORK, WS, TARGET);
        var copy = FeedbackCopy.builder()
                .kind(FeedbackCopyKind.FILE_NOTE)
                .state(FeedbackCopyState.WRITE_STARTED)
                .position(1)
                .writeMarker(DeliveryKeys.workMarker(lane(WS, SUBJECT), 1, key, "line-1"))
                .build();

        assertThat(FeedbackRestoreLookup.expectedParts("gitlab:123!4", List.of(copy), key, false))
                .containsExactly("line-1");
    }

    private CheckResult.WithFollowUp read(List<DeliveryMarkers.Marker> found) {
        stub(List.of("summary"), new DeliveryMarkers.Complete(found));
        return (CheckResult.WithFollowUp) restore.check(action);
    }

    private void stub(List<String> expected, DeliveryMarkers.Read result) {
        stub(TARGET, expected, result);
    }

    private void stub(String target, List<String> expected, DeliveryMarkers.Read result) {
        stub(target, expected, result, Set.of(KEY), 1);
    }

    private void stub(
            String target, List<String> expected, DeliveryMarkers.Read result, Set<String> ownKeys, int ownGeneration) {
        stub(target, expected, result, ownKeys, ownGeneration, Set.of());
    }

    private void stub(
            String target,
            List<String> expected,
            DeliveryMarkers.Read result,
            Set<String> ownKeys,
            int ownGeneration,
            Set<String> foreignKeys) {
        stub(target, expected, result, ownKeys, ownGeneration, foreignKeys, Map.of());
    }

    private void stub(
            String target,
            List<String> expected,
            DeliveryMarkers.Read result,
            Set<String> ownKeys,
            int ownGeneration,
            Set<String> foreignKeys,
            Map<String, FeedbackRestoreLookup.StartedPart> startedParts) {
        stub(
                target,
                expected,
                result,
                DeliveryKeys.copyLane(WS, target, SUBJECT, "package"),
                ownKeys,
                ownGeneration,
                foreignKeys,
                startedParts);
    }

    private void stub(
            String target,
            List<String> expected,
            DeliveryMarkers.Read result,
            String ownLane,
            Set<String> ownKeys,
            int ownGeneration,
            Set<String> foreignKeys,
            Map<String, FeedbackRestoreLookup.StartedPart> startedParts) {
        when(lookup.snapshot(WS, feedbackId, KEY, false, null))
                .thenReturn(Optional.of(new FeedbackRestoreLookup.Snapshot(
                        work(target),
                        feedbackId,
                        SUBJECT,
                        List.of(SUBJECT, OTHER, AUTHOR),
                        expected,
                        List.of(),
                        List.of(),
                        ownLane,
                        ownKeys,
                        ownGeneration,
                        foreignKeys,
                        startedParts)));
        when(markers.read(WS, work(target))).thenReturn(result);
    }

    private static DeliveryMarkers.WorkItem work(String target) {
        return new DeliveryMarkers.WorkItem(11L, target, "https://github.com", "group/project");
    }

    private static DeliveryMarkers workReader() {
        var reader = mock(DeliveryMarkers.class);
        when(reader.reads(DeliveryMarkers.WorkItem.class)).thenReturn(true);
        return reader;
    }

    private static DeliveryMarkers.Marker marker(String key, String part, String lane, int generation, boolean draft) {
        return new DeliveryMarkers.Marker(key, "ref-" + key, null, lane, generation, part, null, List.of(), draft);
    }

    private static String lane(long workspaceId, long accountId) {
        return DeliveryKeys.copyLane(workspaceId, TARGET, accountId, "package");
    }
}
