package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.delivery.action.ActionResult;
import de.tum.cit.aet.hephaestus.delivery.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.delivery.action.CheckResult;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyReadRequest;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyReadback;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyUpdateKind;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyUpdateReceipt;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackAnchor;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyReader;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendState;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackTarget;
import de.tum.cit.aet.hephaestus.delivery.spi.LineNoteWriter;
import de.tum.cit.aet.hephaestus.delivery.spi.SummaryHandle;
import de.tum.cit.aet.hephaestus.delivery.spi.SummaryWriter;
import de.tum.cit.aet.hephaestus.delivery.spi.WorkCopyGenerations;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.FeedbackOwnCopyEditor;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.FeedbackTargetResolverMocks;
import de.tum.cit.aet.hephaestus.platform.egress.SilentModeQuery;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

class WorkCopyGenerationsAdapterTest extends AbstractFeedbackDeliveryIntegrationTest {
    @Autowired
    private WorkCopyGenerations generations;

    @Test
    void replacesAnUnstartedPostAndKeepsTheFoundPartProvisionalUntilTheEditIsConfirmed() {
        prepare(false);
        UUID original = newestAction();
        String oldKey = DeliveryKeys.key(DeliveryKeys.Kind.WORK, workspace.getId(), "lost copy");
        var found = new WorkCopyGenerations.FoundPart("summary", "provider-note", null, oldKey, 5, null);

        assertThat(generations.adoptAfterRestore(workspace.getId(), original, developerId, lane(), 5, List.of(found)))
                .isEqualTo(WorkCopyGenerations.Adoption.REPLACED);

        UUID replacement = newestAction();
        assertThat(replacement).isNotEqualTo(original);
        assertThat(jdbc.queryForObject("SELECT stop_reason FROM agent_action WHERE id = ?", String.class, original))
                .isEqualTo("SUPERSEDED");
        var copyId = children().getFirst().getId();
        assertThat(current()
                        .getComposition()
                        .path("restoreProvisional")
                        .path(copyId.toString())
                        .path("marker")
                        .asString())
                .isEqualTo(DeliveryKeys.workMarker(lane(), 5, oldKey, "summary"));
        assertThat(DeliveryKeys.workMarkerOf(
                        Objects.requireNonNull(children().getFirst().getWriteMarker())))
                .hasValueSatisfying(marker -> assertThat(marker.gen()).isEqualTo(6));

        newSender().send(workspace.getId(), feedbackId);

        assertThat(current().getDeliveredAt()).isNull();
        assertThat(children().getFirst().getExternalRef()).isNull();
        assertThat(provider.summaryCreates).isZero();
    }

    @Test
    void adoptsTheSummaryAndSkipsThePackageMarker() {
        prepare(false);
        long workspaceId = workspace.getId();
        UUID original = newestAction();
        String key = DeliveryKeys.key(DeliveryKeys.Kind.WORK, workspaceId, "lost review");
        var review = new WorkCopyGenerations.FoundPart("package", "provider-review", null, key, 5, null);
        var summary = new WorkCopyGenerations.FoundPart("summary", "provider-summary", null, key, 5, null);

        assertThat(generations.adoptAfterRestore(
                        workspaceId, original, developerId, lane(), 5, List.of(review, summary)))
                .isEqualTo(WorkCopyGenerations.Adoption.REPLACED);

        var provisional = current().getComposition().path("restoreProvisional");
        assertThat(provisional.size()).isEqualTo(1);
        assertThat(provisional
                        .path(children().getFirst().getId().toString())
                        .path("nativeRef")
                        .asString())
                .isEqualTo(summary.nativeRef());
        assertThat(DeliveryKeys.workMarkerOf(
                        Objects.requireNonNull(children().getFirst().getWriteMarker())))
                .hasValueSatisfying(marker -> assertThat(marker.gen()).isEqualTo(6));
    }

    @Test
    void aPackageMarkerAloneRaisesTheFloorWithoutPostingACopy() {
        prepare(false);
        long workspaceId = workspace.getId();
        UUID original = newestAction();
        String key = DeliveryKeys.key(DeliveryKeys.Kind.WORK, workspaceId, "lost review");
        var review = new WorkCopyGenerations.FoundPart("package", "provider-review", null, key, 5, null);

        assertThat(generations.adoptAfterRestore(workspaceId, original, developerId, lane(), 5, List.of(review)))
                .isEqualTo(WorkCopyGenerations.Adoption.REPLACED);
        assertThat(current().getComposition().path("restoreProvisional").size()).isZero();
        assertThat(DeliveryKeys.workMarkerOf(
                        Objects.requireNonNull(children().getFirst().getWriteMarker())))
                .hasValueSatisfying(marker -> assertThat(marker.gen()).isEqualTo(6));

        newSender().send(workspaceId, feedbackId);

        assertThat(current().getDeliveredAt()).isNull();
        assertThat(provider.summaryCreates).isZero();
    }

    /**
     * The interleaving of a rejection: it holds the feedback, adoption locks the action, and the rejection then
     * withdraws that action. Adoption backs out instead of waiting for the feedback, so the rejection completes.
     */
    @Test
    void backsOutWithoutWaitingWhileARejectionHoldsTheFeedback() throws Exception {
        prepare(false);
        long workspaceId = workspace.getId();
        UUID original = newestAction();
        String copyLane = lane();
        String key = DeliveryKeys.key(DeliveryKeys.Kind.WORK, workspaceId, "lost copy");
        var found = List.of(new WorkCopyGenerations.FoundPart("summary", "provider-note", null, key, 5, null));
        var locked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var rejection = CompletableFuture.runAsync(() -> new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> {
                    var row = feedback.lockByIdAndWorkspaceId(feedbackId, workspaceId)
                            .orElseThrow();
                    locked.countDown();
                    await(release);
                    sendQueue.queue(row, FeedbackSendAction.POST, FeedbackSendState.DONE);
                }));
        assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();

        var adoption = generations.adoptAfterRestore(workspaceId, original, developerId, copyLane, 5, found);
        release.countDown();
        rejection.get(10, TimeUnit.SECONDS);

        assertThat(adoption).isEqualTo(WorkCopyGenerations.Adoption.BUSY);
        assertThat(jdbc.queryForObject("SELECT stop_reason FROM agent_action WHERE id = ?", String.class, original))
                .isEqualTo("WITHDRAWN");
        assertThat(current().getComposition().has("restoreProvisional")).isFalse();
        assertThat(generations.adoptAfterRestore(workspaceId, original, developerId, copyLane, 5, found))
                .isEqualTo(WorkCopyGenerations.Adoption.GONE);
    }

    @Test
    void leavesAStartedActionAlone() {
        prepare(false);
        var attempt = claimSend(feedbackId);
        assertThat(attempt.fence().beginWrite()).isTrue();

        assertThat(generations.adoptAfterRestore(workspace.getId(), attempt.id(), developerId, lane(), 5, List.of()))
                .isEqualTo(WorkCopyGenerations.Adoption.STARTED);
        assertThat(newestAction()).isEqualTo(attempt.id());
    }

    @Test
    void publishesHistoryOnlyAfterReadingBackTheEditMarker() {
        prepare(false);
        UUID nativeRef = UUID.randomUUID();
        String oldKey = DeliveryKeys.key(DeliveryKeys.Kind.WORK, workspace.getId(), "lost copy");
        provider.physical.put(nativeRef, "Previous provider text");
        provider.markers.put(nativeRef, DeliveryKeys.workMarker(lane(), 5, oldKey, "summary"));
        var found = new WorkCopyGenerations.FoundPart("summary", nativeRef.toString(), null, oldKey, 5, null);
        assertThat(generations.adoptAfterRestore(
                        workspace.getId(), newestAction(), developerId, lane(), 5, List.of(found)))
                .isEqualTo(WorkCopyGenerations.Adoption.REPLACED);

        var reader = mock(FeedbackCopyReader.class);
        when(reader.kind()).thenReturn(IntegrationKind.GITHUB);
        when(reader.read(eq(target), anyList())).thenAnswer(call -> {
            List<CopyReadRequest> requests = call.getArgument(1);
            assertThat(requests).hasSize(1);
            var request = requests.getFirst();
            assertThat(request.externalRef()).isEqualTo(nativeRef.toString());
            assertThat(request.writeMarker()).isEqualTo(provider.markers.get(nativeRef));
            String body = provider.physical.get(nativeRef);
            return List.of(
                    new CopyReadback(request.copyId(), CopyReadback.Status.FOUND, body, body, null, false, false));
        });
        var editor = new FeedbackOwnCopyEditor(
                copies,
                feedback,
                List.of(reader),
                List.of(provider),
                List.of(provider),
                transactions,
                visibility,
                FeedbackTargetResolverMocks.unmoved(),
                Clock.systemUTC());
        var edited = newSender(provider, mock(SilentModeQuery.class), editor);
        edited.send(workspace.getId(), feedbackId);

        assertThat(provider.updates).isEqualTo(1);
        assertThat(current().getDeliveredAt()).isNull();
        assertThat(provider.physical.get(nativeRef)).isEqualTo(current().getBody());

        due();
        edited.send(workspace.getId(), feedbackId);

        assertThat(provider.updates).isEqualTo(1);
        assertThat(provider.summaryCreates).isZero();
        assertThat(current().getDeliveredAt()).isNotNull();
        assertThat(children().getFirst().getExternalRef()).isEqualTo(nativeRef.toString());
    }

    @Test
    void adoptsAPostedSummaryAtItsOwnGenerationBelowANewerDraft() {
        prepare(false);
        long workspaceId = workspace.getId();
        String copyLane = lane();
        UUID nativeRef = UUID.randomUUID();
        String oldKey = DeliveryKeys.key(DeliveryKeys.Kind.WORK, workspaceId, "lost copy");
        provider.physical.put(nativeRef, "Previous provider text");
        provider.markers.put(nativeRef, DeliveryKeys.workMarker(copyLane, 5, oldKey, "summary"));
        // A pending review at generation 6 raises the floor. It is a draft, so only the summary at 5 is found.
        String url = "https://example.test/comments/" + nativeRef;
        var found = new WorkCopyGenerations.FoundPart("summary", nativeRef.toString(), null, oldKey, 5, url);

        assertThat(generations.adoptAfterRestore(workspaceId, newestAction(), developerId, copyLane, 6, List.of(found)))
                .isEqualTo(WorkCopyGenerations.Adoption.REPLACED);
        assertThat(DeliveryKeys.workMarkerOf(
                        Objects.requireNonNull(children().getFirst().getWriteMarker())))
                .hasValueSatisfying(marker -> assertThat(marker.gen()).isEqualTo(7));

        var sender = newSender(provider, mock(SilentModeQuery.class), markerEditor());
        sender.send(workspaceId, feedbackId);
        assertThat(provider.updates).isEqualTo(1);
        assertThat(provider.physical.get(nativeRef)).isEqualTo(current().getBody());

        due();
        sender.send(workspaceId, feedbackId);
        var adopted = children().getFirst();
        assertThat(adopted.getState()).isEqualTo(FeedbackCopyState.POSTED);
        assertThat(adopted.getExternalRef()).isEqualTo(nativeRef.toString());
        assertThat(adopted.getExternalUrl()).isEqualTo(url);
        assertThat(provider.summaryCreates).isZero();
    }

    @ParameterizedTest
    @EnumSource(
            value = CopyUpdateKind.class,
            names = {"UNSUPPORTED", "TRANSIENT", "WRITTEN_BY_ANOTHER_ACCOUNT"})
    void leavesPublishedHistoryEmptyWhenTheProviderRefusesOrCannotConfirmTheEdit(CopyUpdateKind outcome) {
        prepare(false);
        String oldKey = DeliveryKeys.key(DeliveryKeys.Kind.WORK, workspace.getId(), "lost copy");
        String oldMarker = DeliveryKeys.workMarker(lane(), 5, oldKey, "summary");
        var found = new WorkCopyGenerations.FoundPart("summary", "provider-note", null, oldKey, 5, null);
        UUID copyId = children().getFirst().getId();
        assertThat(generations.adoptAfterRestore(
                        workspace.getId(), newestAction(), developerId, lane(), 5, List.of(found)))
                .isEqualTo(WorkCopyGenerations.Adoption.REPLACED);

        var reader = mock(FeedbackCopyReader.class);
        when(reader.kind()).thenReturn(IntegrationKind.GITHUB);
        when(reader.read(target, List.of(new CopyReadRequest(copyId, found.nativeRef(), null, oldMarker, null))))
                .thenReturn(List.of(new CopyReadback(
                        copyId, CopyReadback.Status.FOUND, "Lost content", "Lost content", null, false, false)));
        var writer = mock(SummaryWriter.class);
        when(writer.kind()).thenReturn(IntegrationKind.GITHUB);
        var handle = new SummaryHandle(found.nativeRef(), null);
        when(writer.updateSummary(eq(target), eq(handle), any()))
                .thenReturn(new CopyUpdateReceipt(copyId, outcome, null, null, null));
        var editor = new FeedbackOwnCopyEditor(
                copies,
                feedback,
                List.of(reader),
                List.of(writer),
                List.of(provider),
                transactions,
                visibility,
                FeedbackTargetResolverMocks.unmoved(),
                Clock.systemUTC());

        newSender(provider, mock(SilentModeQuery.class), editor).send(workspace.getId(), feedbackId);

        verify(writer).updateSummary(eq(target), eq(handle), any());
        assertThat(current().getDeliveredAt()).isNull();
        var copy = children().getFirst();
        assertThat(copy.getExternalRef()).isNull();
        // The found part is still on the work, so the copy is never recorded absent.
        assertThat(copy.getState()).isEqualTo(FeedbackCopyState.WRITE_STARTED);
        assertThat(copy.getReadback()).isNotEqualTo(FeedbackCopyReadback.ABSENT);
        assertThat(provider.summaryCreates).isZero();
    }

    @Test
    void leavesPlannedCopiesInPlaceWhenARestoreCheckProvesAWrite() {
        prepare(true);
        var attempt = claimSend(feedbackId);
        ActionTestSupport.expireLease(jdbc, executionLane(feedbackId));
        UUID token = UUID.randomUUID();
        assertThat(jdbc.update("""
            UPDATE agent_action
               SET restore_barrier_at = clock_timestamp(), restore_outcome = 'PENDING',
                   check_token = ?, check_leased_until = clock_timestamp() + interval '1 minute'
             WHERE id = ?
            """, token, attempt.id())).isEqualTo(1);

        assertThat(ActionTestSupport.recordRestoreFound(context, attempt, token, "provider-summary"))
                .isTrue();

        assertThat(jdbc.queryForMap("SELECT state, restore_outcome FROM agent_action WHERE id = ?", attempt.id()))
                .containsEntry("state", "DONE")
                .containsEntry("restore_outcome", "FOUND");
        assertThat(newestAction()).isEqualTo(attempt.id());
        assertThat(children())
                .extracting(FeedbackCopy::getState)
                .containsExactly(FeedbackCopyState.PLANNED, FeedbackCopyState.PLANNED);
        newSender().send(workspace.getId(), feedbackId);
        assertThat(provider.summaryCreates).isZero();
    }

    @Test
    void queuesThePlannedCopiesWhenARestoreCheckProvesOnlyAnEarlierWrite() {
        prepare(true);
        var attempt = claimSend(feedbackId);
        ActionTestSupport.expireLease(jdbc, executionLane(feedbackId));
        UUID token = UUID.randomUUID();
        assertThat(jdbc.update("""
            UPDATE agent_action
               SET restore_barrier_at = clock_timestamp(), restore_outcome = 'PENDING',
                   check_token = ?, check_leased_until = clock_timestamp() + interval '1 minute'
             WHERE id = ?
            """, token, attempt.id())).isEqualTo(1);

        assertThat(ActionTestSupport.recordRestoreDecision(
                        context, attempt, token, new CheckResult.Found("provider-summary", false)))
                .isTrue();

        assertThat(jdbc.queryForMap("SELECT state, restore_outcome FROM agent_action WHERE id = ?", attempt.id()))
                .containsEntry("state", "DONE")
                .containsEntry("restore_outcome", "FOUND");
        assertThat(children())
                .extracting(FeedbackCopy::getState)
                .containsExactly(FeedbackCopyState.PLANNED, FeedbackCopyState.PLANNED);
        // The check read only the earlier write, so the planned copies get a send of their own.
        assertThat(newestAction()).isNotEqualTo(attempt.id());
    }

    @Test
    void leavesAnEndedActionAlone() {
        prepare(false);
        var attempt = claimSend(feedbackId);
        ActionTestSupport.record(context, attempt, new ActionResult.Done(null));
        UUID latest = newestAction();

        assertThat(generations.adoptAfterRestore(workspace.getId(), attempt.id(), developerId, lane(), 5, List.of()))
                .isEqualTo(WorkCopyGenerations.Adoption.GONE);
        assertThat(newestAction()).isEqualTo(latest);
    }

    @Test
    void repeatingAdoptionLeavesTheReplacementAndKeysAlone() {
        prepare(false);
        long workspaceId = workspace.getId();
        UUID original = newestAction();
        String originalKey = deliveryKey(original);
        String copyLane = lane();
        String oldKey = DeliveryKeys.key(DeliveryKeys.Kind.WORK, workspaceId, "lost copy");
        var found = new WorkCopyGenerations.FoundPart("summary", "provider-note", null, oldKey, 5, null);
        assertThat(generations.adoptAfterRestore(workspaceId, original, developerId, copyLane, 5, List.of(found)))
                .isEqualTo(WorkCopyGenerations.Adoption.REPLACED);

        UUID replacement = newestAction();
        String replacementKey = deliveryKey(replacement);
        var composition = current().getComposition().deepCopy();
        assertThat(replacementKey).isNotEqualTo(originalKey).isNotEqualTo(oldKey);

        assertThat(generations.adoptAfterRestore(workspaceId, original, developerId, copyLane, 5, List.of(found)))
                .isEqualTo(WorkCopyGenerations.Adoption.GONE);

        assertThat(newestAction()).isEqualTo(replacement);
        assertThat(deliveryKey(original)).isEqualTo(originalKey);
        assertThat(deliveryKey(replacement)).isEqualTo(replacementKey);
        assertThat(current().getComposition()).isEqualTo(composition);
        assertThat(jdbc.queryForObject("""
                SELECT last_generation FROM work_copy_generation WHERE workspace_id = ? AND copy_lane = ?
                """, Integer.class, workspaceId, copyLane))
                .isEqualTo(6);
    }

    @ParameterizedTest
    @CsvSource({
        "GITHUB, github:123#31, PRRC_example, PRRT_example",
        "GITLAB, gitlab:123!31, gid://gitlab/Note/42, gid://gitlab/Discussion/7"
    })
    void editsAndReadsBackAnAnchoredPartInItsOriginalThread(
            IntegrationKind kind, String providerTarget, String nativeRef, String threadRef) {
        long workspaceId = workspace.getId();
        workIs(itemId, providerTarget);
        target = new FeedbackTarget(
                target.item(),
                new WorkspaceConnectionRef(kind, workspaceId, "https://example.test", 1L),
                target.version());
        prepare(true);
        var note = children().get(1);
        var anchor = new FeedbackAnchor("src/A.java", 10, 12, note.getSide());
        String oldKey = DeliveryKeys.key(DeliveryKeys.Kind.WORK, workspaceId, "lost note");
        String oldMarker = DeliveryKeys.workMarker(lane(), 5, oldKey, "line-1");
        String url = "https://example.test/notes/42";
        var found = new WorkCopyGenerations.FoundPart("line-1", nativeRef, threadRef, oldKey, 5, url);
        assertThat(generations.adoptAfterRestore(workspaceId, newestAction(), developerId, lane(), 5, List.of(found)))
                .isEqualTo(WorkCopyGenerations.Adoption.REPLACED);

        var reader = mock(FeedbackCopyReader.class);
        when(reader.kind()).thenReturn(kind);
        var oldRead = new CopyReadRequest(note.getId(), nativeRef, threadRef, oldMarker, anchor);
        when(reader.read(target, List.of(oldRead)))
                .thenReturn(List.of(new CopyReadback(
                        note.getId(),
                        CopyReadback.Status.FOUND,
                        "Lost content",
                        "Lost content",
                        anchor,
                        false,
                        false)));

        var writer = mock(LineNoteWriter.class);
        when(writer.kind()).thenReturn(kind);
        when(writer.editOwn(eq(target), anyList())).thenAnswer(call -> {
            List<LineNoteWriter.OwnedEdit> edits = call.getArgument(1);
            assertThat(edits).singleElement().satisfies(edit -> {
                assertThat(edit.copy().externalRef()).isEqualTo(nativeRef);
                assertThat(edit.copy().threadRef()).isEqualTo(threadRef);
                assertThat(edit.previousWriteKey()).isEqualTo(oldKey + ":line-1");
            });
            return List.of(new CopyUpdateReceipt(note.getId(), CopyUpdateKind.EDITED, nativeRef, null, null));
        });
        var editor = new FeedbackOwnCopyEditor(
                copies,
                feedback,
                List.of(reader),
                List.of(provider),
                List.of(writer),
                transactions,
                visibility,
                FeedbackTargetResolverMocks.unmoved(),
                Clock.systemUTC());
        var sender = newSender(writer, mock(SilentModeQuery.class), editor);
        sender.send(workspaceId, feedbackId);
        var updated = children().get(1);
        assertThat(updated.getExternalRef()).isNull();

        var newRead = new CopyReadRequest(
                note.getId(), nativeRef, threadRef, Objects.requireNonNull(updated.getWriteMarker()), anchor);
        when(reader.read(target, List.of(newRead)))
                .thenReturn(List.of(new CopyReadback(
                        note.getId(), CopyReadback.Status.FOUND, "New content", "New content", anchor, false, false)));
        due();
        sender.send(workspaceId, feedbackId);
        verify(writer).editOwn(eq(target), anyList());
        assertThat(children().get(1).getExternalRef()).isEqualTo(nativeRef);
        assertThat(children().get(1).getThreadRef()).isEqualTo(threadRef);
        assertThat(children().get(1).getExternalUrl()).isEqualTo(url);
    }

    @ParameterizedTest
    @ValueSource(strings = {"github:123#31", "gitlab:123!31"})
    void refusesToAdoptAnAnchoredPartWithoutItsThread(String providerTarget) {
        workIs(itemId, providerTarget);
        prepare(true);
        UUID original = newestAction();
        String oldKey = DeliveryKeys.key(DeliveryKeys.Kind.WORK, workspace.getId(), "lost note");
        var found = new WorkCopyGenerations.FoundPart("line-1", "gid://gitlab/Note/42", null, oldKey, 5, null);

        assertThatThrownBy(() -> generations.adoptAfterRestore(
                        workspace.getId(), original, developerId, lane(), 5, List.of(found)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(newestAction()).isEqualTo(original);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "blank thread",
                "shared native reference",
                "blank package reference",
                "invalid package key",
                "generation above the floor"
            })
    void refusesAFoundPartWhoseLocatorIsInvalid(String refusal) {
        long workspaceId = workspace.getId();
        prepare(true);
        UUID original = newestAction();
        String key = DeliveryKeys.key(DeliveryKeys.Kind.WORK, workspaceId, "lost review");
        var summary = part("summary", "provider-summary", null, key, 5);
        var found = switch (refusal) {
            case "blank thread" -> List.of(summary, part("line-1", "PRRC_example", " ", key, 5));
            case "shared native reference" -> List.of(part("package", "provider-summary", null, key, 5), summary);
            case "blank package reference" -> List.of(part("package", " ", null, key, 5), summary);
            case "invalid package key" -> List.of(part("package", "provider-review", null, "no-key", 5), summary);
            default -> List.of(part("summary", "provider-summary", null, key, 6));
        };

        assertThatThrownBy(() -> generations.adoptAfterRestore(workspaceId, original, developerId, lane(), 5, found))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(newestAction()).isEqualTo(original);
        assertThat(current().getComposition().has("restoreProvisional")).isFalse();
    }

    private static WorkCopyGenerations.FoundPart part(
            String name, String nativeRef, @Nullable String threadRef, String key, int generation) {
        return new WorkCopyGenerations.FoundPart(name, nativeRef, threadRef, key, generation, null);
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }

    /** An editor whose reader finds a summary only while the provider's copy carries the requested marker. */
    private FeedbackOwnCopyEditor markerEditor() {
        var reader = mock(FeedbackCopyReader.class);
        when(reader.kind()).thenReturn(IntegrationKind.GITHUB);
        when(reader.read(eq(target), anyList())).thenAnswer(call -> {
            List<CopyReadRequest> requests = call.getArgument(1);
            return requests.stream()
                    .map(request -> {
                        UUID ref = UUID.fromString(request.externalRef());
                        String body = provider.physical.get(ref);
                        if (body == null) return CopyReadback.refused(request.copyId(), CopyReadback.Status.GONE);
                        if (!request.writeMarker().equals(provider.markers.get(ref)))
                            return CopyReadback.refused(request.copyId(), CopyReadback.Status.NOT_OWNED);
                        return new CopyReadback(
                                request.copyId(), CopyReadback.Status.FOUND, body, body, null, false, false);
                    })
                    .toList();
        });
        return new FeedbackOwnCopyEditor(
                copies,
                feedback,
                List.of(reader),
                List.of(provider),
                List.of(provider),
                transactions,
                visibility,
                FeedbackTargetResolverMocks.unmoved(),
                Clock.systemUTC());
    }

    private UUID newestAction() {
        return Objects.requireNonNull(
                jdbc.queryForObject("""
                SELECT id FROM agent_action WHERE workspace_id = ? AND starts_with(idempotency_key, ?)
                ORDER BY created_at DESC, id DESC LIMIT 1
                """, UUID.class, workspace.getId(), "feedback:" + feedbackId + ":"));
    }

    private String lane() {
        return DeliveryKeys.workMarkerOf(
                        Objects.requireNonNull(children().getFirst().getWriteMarker()))
                .map(DeliveryKeys.WorkMarker::lane)
                .orElseThrow();
    }

    private String deliveryKey(UUID actionId) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT delivery_key FROM agent_action WHERE workspace_id = ? AND id = ?",
                String.class,
                workspace.getId(),
                actionId));
    }

    @Test
    void adoptsTheFoundPartInTheLaneOfTheAccountThatTheAuthorClaimed() {
        long claimed = developerId;
        var identity = prepareForAnUnclaimedAuthor();
        UUID original = newestAction();
        String oldLane = lane();
        String oldKey = DeliveryKeys.key(DeliveryKeys.Kind.WORK, workspace.getId(), "lost copy");
        var found = new WorkCopyGenerations.FoundPart("summary", "provider-note", null, oldKey, 5, null);

        claimAuthor(claimed, identity);

        assertThat(generations.adoptAfterRestore(workspace.getId(), original, claimed, oldLane, 5, List.of(found)))
                .isEqualTo(WorkCopyGenerations.Adoption.REPLACED);
        assertThat(lane()).isNotEqualTo(oldLane);
        assertThat(current()
                        .getComposition()
                        .path("restoreProvisional")
                        .path(children().getFirst().getId().toString())
                        .path("marker")
                        .asString())
                .isEqualTo(DeliveryKeys.workMarker(oldLane, 5, oldKey, "summary"));
        newSender().send(workspace.getId(), feedbackId);
        assertThat(provider.summaryCreates).isZero();
    }
}
