package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyUnresolved;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.delivery.action.ActionResult;
import de.tum.cit.aet.hephaestus.delivery.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.delivery.action.CheckResult;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.delivery.spi.CommentAnchor;
import de.tum.cit.aet.hephaestus.delivery.spi.CommentCopyReader;
import de.tum.cit.aet.hephaestus.delivery.spi.CommentTarget;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyReadRequest;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyReadback;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyUpdateKind;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyUpdateReceipt;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendState;
import de.tum.cit.aet.hephaestus.delivery.spi.InlineCommentWriter;
import de.tum.cit.aet.hephaestus.delivery.spi.SummaryCommentWriter;
import de.tum.cit.aet.hephaestus.delivery.spi.SummaryReceipt;
import de.tum.cit.aet.hephaestus.delivery.spi.WorkCopyGenerations;
import de.tum.cit.aet.hephaestus.mentor.adapter.privacy.PracticesPersonDataCatalog;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.FeedbackOwnCopyEditor;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.FeedbackTargetResolver;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.FeedbackTargetResolverMocks;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheck;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheckFacts;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.platform.egress.SilentModeQuery;
import de.tum.cit.aet.hephaestus.reviews.review.FeedbackReviews;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems;
import de.tum.cit.aet.hephaestus.work.registry.ItemSourceRegistry;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemSource;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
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
        assertThat(children().getFirst().getObservedMarker())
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

        assertThat(children().getFirst().getEditedRef()).isEqualTo(summary.nativeRef());
        assertThat(DeliveryKeys.workMarkerOf(
                        Objects.requireNonNull(children().getFirst().getWriteMarker())))
                .hasValueSatisfying(marker -> assertThat(marker.gen()).isEqualTo(6));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldRememberADeletionEvenWhenTheMarkWasRemovedBeforeConfirmation(boolean started) {
        prepare(false);
        long ws = workspace.getId();
        String key = DeliveryKeys.key(DeliveryKeys.Kind.WORK, ws, "previous comment");
        var found = new WorkCopyGenerations.FoundPart("summary", "comment", null, key, 5, "https://example.test/old");
        assertThat(generations.adoptAfterRestore(ws, newestAction(), developerId, lane(), 5, List.of(found)))
                .isEqualTo(WorkCopyGenerations.Adoption.REPLACED);
        UUID id = children().getFirst().getId();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            if (started) {
                assertThat(copies.beginWrite(ws, feedbackId, id, Instant.now(), "comment", null))
                        .isOne();
                assertThat(copies.recordError(ws, feedbackId, id, "DELIVERY_UNCONFIRMED", "UNKNOWN", "No answer"))
                        .isOne();
            }
            context.getBean(CommentWishes.class).selectCorrections(current(), true);
            context.getBean(CommentWishes.class).selectCorrections(current(), false);
            assertThat(copies.confirmCorrection(ws, feedbackId, id, "RETRACTED"))
                    .isOne();
        });
        var after = children().getFirst();
        assertThat(after.getWanted()).isEqualTo("PRESENT");
        assertThat(after.getSeen()).isEqualTo("GONE");
        assertThat(after.located()).isFalse();
        if (started) {
            assertThat(after.getReadback()).isEqualTo(FeedbackCopyReadback.UNKNOWN);
            assertThat(after.getStopReason()).isEqualTo(FeedbackStopReason.DELIVERY_UNCONFIRMED);
        } else {
            assertThat(after.getState()).isEqualTo(FeedbackCopyState.PLANNED);
            var reader = mock(CommentCopyReader.class);
            when(reader.kind()).thenReturn(IntegrationKind.GITHUB);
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
            newSender(provider, mock(SilentModeQuery.class), editor).send(ws, feedbackId);
            verify(reader, never()).read(any(), anyList());
            assertThat(provider.updates).isZero();
            assertThat(sends.findById(feedbackId).orElseThrow().getAction()).isEqualTo(FeedbackSendAction.POST);
            provider.summaryFailure = Failure.NOT_TAKEN;
            newSender().send(ws, feedbackId);
            var refused = children().getFirst();
            assertThat(refused.getState()).isEqualTo(FeedbackCopyState.FAILED);
            assertThat(refused.getSeen()).isEqualTo("GONE");
            assertThat(refused.located()).isFalse();
            store.retry(ws, feedbackId, developerId);
            provider.summaryFailure = Failure.AFTER_CREATE;
            newSender().send(ws, feedbackId);
            var pending = children().getFirst();
            assertThat(provider.summaryCreates).isOne();
            assertThat(pending.getState()).isEqualTo(FeedbackCopyState.WRITE_STARTED);
            assertThat(pending.getEditedRef()).isNull();
            assertThat(pending.getEditedUrl()).isNull();
            var person = new PersonScope(developerId, List.of(), List.of());
            var contributor = context.getBean(PracticesPersonDataCatalog.class).contributors().stream()
                    .filter(c -> c.store().equals("feedback_copy"))
                    .findFirst()
                    .orElseThrow();
            var selected = contributor.select(person);
            var refusal = catchThrowableOfType(
                    PersonDataCopyUnresolved.class, () -> contributor.externalDeliveries(selected));
            assertThat(refusal.copies())
                    .singleElement()
                    .satisfies(delivery -> assertThat(delivery.locator())
                            .contains(id.toString())
                            .doesNotContain("https://example.test/old"));
            assertThatThrownBy(() -> contributor.prepareErasure(selected, person))
                    .isInstanceOf(PersonDataCopyUnresolved.class);
        }
    }

    private UUID adoptSummaryAndDeletedNote() {
        prepare(true);
        long ws = workspace.getId();
        UUID ref = UUID.randomUUID();
        String key = DeliveryKeys.key(DeliveryKeys.Kind.WORK, ws, "previous comments");
        provider.physical.put(ref, "Previous provider text");
        provider.markers.put(ref, DeliveryKeys.workMarker(lane(), 5, key, "summary"));
        var summary = new WorkCopyGenerations.FoundPart("summary", ref.toString(), null, key, 5, null);
        var note = new WorkCopyGenerations.FoundPart(
                "line-1", "old-note", "old-thread", key, 5, "https://example.test/old-note");
        assertThat(generations.adoptAfterRestore(ws, newestAction(), developerId, lane(), 5, List.of(summary, note)))
                .isEqualTo(WorkCopyGenerations.Adoption.REPLACED);
        UUID id = children().get(1).getId();
        assertThat(copies.confirmCorrection(ws, feedbackId, id, "RETRACTED")).isOne();
        return ref;
    }

    private void queueCopies() {
        long ws = workspace.getId();
        new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> sendQueue.queue(
                        feedback.lockByIdAndWorkspaceId(feedbackId, ws).orElseThrow(),
                        FeedbackSendAction.POST,
                        FeedbackSendState.PENDING));
    }

    @Test
    void shouldReadBackAReplacementPostBeforeEditingARestoredSummary() {
        UUID ref = adoptSummaryAndDeletedNote();
        long ws = workspace.getId();
        var summary = children().getFirst();
        var note = children().get(1);
        assertThat(copies.withholdCopy(ws, feedbackId, summary.getId(), "RESULT_MARKED_INCORRECT"))
                .isOne();
        queueCopies();
        assertThat(sends.findById(feedbackId).orElseThrow().getAction()).isEqualTo(FeedbackSendAction.POST);
        jdbc.update("UPDATE agent_action SET attempts=max_attempts-1 WHERE id=?", newestAction());
        provider.noteFailure = Failure.AFTER_CREATE;
        newSender().send(ws, feedbackId);
        assertThat(children().get(1).getState()).isEqualTo(FeedbackCopyState.WRITE_STARTED);
        assertThat(provider.noteCreates).isOne();
        assertThat(copies.restoreUnsent(ws, feedbackId)).isOne();
        assertThat(children().getFirst().located()).isTrue();

        store.recheck(ws, feedbackId, developerId);
        assertThat(sends.findById(feedbackId).orElseThrow().getAction()).isEqualTo(FeedbackSendAction.POST);
        newSender().send(ws, feedbackId);
        assertThat(children().get(1).getExternalRef()).isEqualTo(note.getId().toString());
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.PLANNED);
        assertThat(sends.findById(feedbackId).orElseThrow().getAction()).isEqualTo(FeedbackSendAction.EDIT);
        var edit = newSender(provider, mock(SilentModeQuery.class), markerEditor());
        edit.send(ws, feedbackId);
        due();
        edit.send(ws, feedbackId);
        assertThat(children().getFirst().getExternalRef()).isEqualTo(ref.toString());
        assertThat(current().getState()).isEqualTo(FeedbackState.DELIVERED);
        assertThat(provider.noteCreates).isOne();
        assertThat(provider.updates).isOne();
    }

    private Sender limitSummaryEdit() {
        adoptSummaryAndDeletedNote();
        var edit = newSender(provider, mock(SilentModeQuery.class), markerEditor());
        provider.updateFailure = Failure.LIMITED;
        edit.send(workspace.getId(), feedbackId);
        assertThat(provider.updates).isOne();
        assertThat(children().getFirst().getReadback()).isEqualTo(FeedbackCopyReadback.ABSENT);
        provider.updateFailure = Failure.NONE;
        due();
        return edit;
    }

    private void refuseSummaryEdit() {
        var edit = limitSummaryEdit();
        long ws = workspace.getId();
        provider.markers.clear();
        edit.send(ws, feedbackId);
        assertThat(current().getState()).isEqualTo(FeedbackState.UNCONFIRMED);
        assertThat(current().getDeliveredAt()).isNull();
        assertThat(children().get(1).getState()).isEqualTo(FeedbackCopyState.PLANNED);
        assertThat(sends.findById(feedbackId).orElseThrow().getAction()).isEqualTo(FeedbackSendAction.POST);
    }

    private UUID queueNewerFeedback() {
        return Objects.requireNonNull(new TransactionTemplate(transactionManager).execute(status -> {
            var next = onAnotherReview(FeedbackState.READY, FeedbackCopyState.PLANNED);
            sendQueue.queue(next, FeedbackSendAction.POST, FeedbackSendState.PENDING);
            return next.getId();
        }));
    }

    @Test
    void shouldReplaceTheUnsentNoteWhenNewerFeedbackOvertakesItsPost() {
        refuseSummaryEdit();
        long ws = workspace.getId();
        UUID post = newestAction();
        UUID newer = queueNewerFeedback();

        newSender().send(ws, feedbackId);
        assertThat(jdbc.queryForObject("SELECT stop_reason FROM agent_action WHERE id=?", String.class, post))
                .isEqualTo("SUPERSEDED");
        assertThat(current().getState()).isEqualTo(FeedbackState.REPLACED);
        assertThat(children()).extracting(FeedbackCopy::getState).containsOnly(FeedbackCopyState.WITHHELD);
        assertThat(feedback.findSuperseded(ws, List.of(feedbackId), developerId))
                .extracting(FeedbackRepository.Superseded::getSupersedingId)
                .containsExactly(newer);
        assertThat(provider.noteCreates).isZero();
    }

    private void sendAfterLosingAccess() {
        var source = mock(ItemSource.class);
        when(source.supports(any())).thenReturn(true);
        when(source.pin(any(), isNull()))
                .thenThrow(new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, "Unavailable"));
        var targets = new FeedbackTargetResolver(
                context.getBean(WorkItems.class),
                context.getBean(FeedbackReviews.class),
                new ItemSourceRegistry(List.of(source)),
                workEvidence);
        newSender(provider, mock(SilentModeQuery.class), markerEditor(), targets)
                .send(workspace.getId(), feedbackId);
        verify(source).pin(any(), isNull());
    }

    private void requestRemovalDuringPost() {
        long ws = workspace.getId();
        var removal = context.getBean(CommentRemoval.class);
        var post = newestAction();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            removal.lock(ws, feedbackId, developerId);
            removal.ask(ws, feedbackId, developerId);
        });
        assertThat(newestAction()).isEqualTo(post);
        assertThat(children().getFirst().needsRemoval()).isTrue();
        assertThat(children().get(1).getState()).isEqualTo(FeedbackCopyState.WITHHELD);
    }

    private void checkOneRemoval() {
        long ws = workspace.getId();
        UUID summary = children().getFirst().getId();
        assertThat(sends.findById(feedbackId).orElseThrow().getAction()).isEqualTo(FeedbackSendAction.RETRACT);
        newSender().send(ws, feedbackId);
        assertThat(provider.deleted).containsExactly(summary);
        assertThat(children().getFirst().getSeen()).isEqualTo("GONE");
        assertThat(sends.findById(feedbackId).orElseThrow().getState()).isEqualTo(FeedbackSendState.DONE);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM agent_action WHERE workspace_id=? AND operation='RETRACT'",
                        Long.class,
                        ws))
                .isOne();
        assertThat(provider.noteCreates).isZero();
    }

    @Test
    void shouldRemoveTheSurvivingCommentWhenNewerFeedbackOvertakesThePost() {
        refuseSummaryEdit();
        requestRemovalDuringPost();
        UUID post = newestAction();
        queueNewerFeedback();

        newSender().send(workspace.getId(), feedbackId);
        assertThat(jdbc.queryForObject("SELECT stop_reason FROM agent_action WHERE id=?", String.class, post))
                .isEqualTo("SUPERSEDED");
        checkOneRemoval();
    }

    @Test
    void shouldRemoveTheSurvivingCommentAfterItsEditFailed() {
        limitSummaryEdit();
        sendAfterLosingAccess();
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.FAILED);
        assertThat(children().getFirst().getLastError()).isNotBlank();
        assertThat(sends.findById(feedbackId).orElseThrow().getAction()).isEqualTo(FeedbackSendAction.POST);
        requestRemovalDuringPost();

        newSender().send(workspace.getId(), feedbackId);
        checkOneRemoval();
    }

    @Test
    void shouldWithholdTheReplacementWhenTheWorkDisappearsDuringAnEdit() {
        limitSummaryEdit();
        UUID edit = newestAction();
        workIs(itemId, null);
        sendAfterLosingAccess();

        assertThat(current().getState()).isEqualTo(FeedbackState.FAILED);
        assertThat(newestAction()).isEqualTo(edit);
        assertThat(jdbc.queryForMap("SELECT state, attempts FROM agent_action WHERE id=?", edit))
                .containsEntry("state", "DONE")
                .containsEntry("attempts", 2);
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.FAILED);
        var note = children().get(1);
        assertThat(note.getState()).isEqualTo(FeedbackCopyState.WITHHELD);
        assertThat(note.getStopReason()).isEqualTo(FeedbackStopReason.ITEM_NOT_VISIBLE);
        assertThat(provider.noteCreates).isZero();
    }

    @Test
    void shouldEditTheSurvivingSummaryBeforePostingAReplacementNote() {
        UUID ref = adoptSummaryAndDeletedNote();
        long ws = workspace.getId();
        UUID id = children().get(1).getId();
        queueCopies();
        var edited = newSender(provider, mock(SilentModeQuery.class), markerEditor());
        edited.send(ws, feedbackId);
        assertThat(provider.updates).isOne();
        due();
        edited.send(ws, feedbackId);
        assertThat(children().getFirst().getExternalRef()).isEqualTo(ref.toString());
        assertThat(children().get(1).getState()).isEqualTo(FeedbackCopyState.PLANNED);
        assertThat(sends.findById(feedbackId).orElseThrow().getAction()).isEqualTo(FeedbackSendAction.POST);
        newSender().send(ws, feedbackId);
        var posted = children().get(1);
        assertThat(posted.getState()).isEqualTo(FeedbackCopyState.POSTED);
        assertThat(posted.getThreadRef()).isNotEqualTo("old-thread");
        assertThat(posted.getExternalRef()).isEqualTo(id.toString());
        assertThat(provider.summaryCreates).isZero();
        assertThat(provider.noteCreates).isOne();
    }

    @ParameterizedTest
    @ValueSource(strings = {"plan", "fail", "withhold"})
    void shouldKeepADeletedCommentGoneWhenItsWriteIsRefused(String decision) {
        prepare(false);
        long ws = workspace.getId();
        var copy = children().getFirst();
        UUID id = copy.getId();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            copies.locate(copy, "comment", "https://example.test/comment", null, "marker", "key");
            assertThat(copies.beginWrite(ws, feedbackId, id, Instant.now(), "comment", null))
                    .isOne();
            assertThat(copies.confirmCorrection(ws, feedbackId, id, "RETRACTED"))
                    .isOne();
            int changed = switch (decision) {
                case "plan" -> copies.planRefused(ws, feedbackId, id);
                case "fail" -> copies.recordNotWritten(ws, feedbackId, id, "Not sent");
                default -> copies.withholdNotWritten(ws, feedbackId, id, "ITEM_NOT_VISIBLE");
            };
            assertThat(changed).isOne();
        });
        assertThat(children().getFirst().getSeen()).isEqualTo("GONE");
        assertThat(children().getFirst().located()).isFalse();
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
        assertThat(children().getFirst().getEditedRef()).isNull();
        assertThat(DeliveryKeys.workMarkerOf(
                        Objects.requireNonNull(children().getFirst().getWriteMarker())))
                .hasValueSatisfying(marker -> assertThat(marker.gen()).isEqualTo(6));

        newSender().send(workspaceId, feedbackId);

        assertThat(current().getDeliveredAt()).isNull();
        assertThat(provider.summaryCreates).isZero();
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

        var reader = mock(CommentCopyReader.class);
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

    @Test
    void shouldRemoveTheSurvivingCommentAfterThePolicyRefusedItsEdit() {
        prepare(false);
        long ws = workspace.getId();
        adoptSummary(UUID.randomUUID(), "Previous provider text");
        doAnswer(call -> new FeedbackCheck(
                        call.getArgument(1),
                        false,
                        FeedbackStopReason.FEEDBACK_OFF,
                        Instant.now(),
                        new FeedbackCheckFacts(0, 0, true, true, true, true, false, false, true, false)))
                .when(gate)
                .evaluate(any(), any());
        newSender(provider, mock(SilentModeQuery.class), markerEditor()).send(ws, feedbackId);
        assertThat(provider.updates).isZero();
        assertThat(children().getFirst().getStopReason()).isEqualTo(FeedbackStopReason.FEEDBACK_OFF);

        var removal = context.getBean(CommentRemoval.class);
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            removal.lock(ws, feedbackId, developerId);
            removal.ask(ws, feedbackId, developerId);
        });
        newSender().send(ws, feedbackId);

        assertThat(provider.deleted).containsExactly(children().getFirst().getId());
    }

    private void adoptSummary(UUID ref, String words) {
        long ws = workspace.getId();
        String key = DeliveryKeys.key(DeliveryKeys.Kind.WORK, ws, "later comment");
        provider.physical.put(ref, words);
        provider.markers.put(ref, DeliveryKeys.workMarker(lane(), 5, key, "summary"));
        var found = new WorkCopyGenerations.FoundPart("summary", ref.toString(), null, key, 5, null);
        assertThat(generations.adoptAfterRestore(ws, newestAction(), developerId, lane(), 5, List.of(found)))
                .isEqualTo(WorkCopyGenerations.Adoption.REPLACED);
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

        var reader = mock(CommentCopyReader.class);
        when(reader.kind()).thenReturn(IntegrationKind.GITHUB);
        when(reader.read(target, List.of(new CopyReadRequest(copyId, found.nativeRef(), null, oldMarker, null))))
                .thenReturn(List.of(new CopyReadback(
                        copyId, CopyReadback.Status.FOUND, "Lost content", "Lost content", null, false, false)));
        var writer = mock(SummaryCommentWriter.class);
        when(writer.kind()).thenReturn(IntegrationKind.GITHUB);
        var handle = new SummaryReceipt(found.nativeRef(), null);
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
        target = new CommentTarget(
                target.item(),
                new WorkspaceConnectionRef(kind, workspaceId, "https://example.test", 1L),
                target.version());
        prepare(true);
        var note = children().get(1);
        var anchor = new CommentAnchor("src/A.java", 10, 12, CommentSides.forComment(note.getSide()));
        String oldKey = DeliveryKeys.key(DeliveryKeys.Kind.WORK, workspaceId, "lost note");
        String oldMarker = DeliveryKeys.workMarker(lane(), 5, oldKey, "line-1");
        String url = "https://example.test/notes/42";
        var found = new WorkCopyGenerations.FoundPart("line-1", nativeRef, threadRef, oldKey, 5, url);
        assertThat(generations.adoptAfterRestore(workspaceId, newestAction(), developerId, lane(), 5, List.of(found)))
                .isEqualTo(WorkCopyGenerations.Adoption.REPLACED);

        var reader = mock(CommentCopyReader.class);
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

        var writer = mock(InlineCommentWriter.class);
        when(writer.kind()).thenReturn(kind);
        when(writer.editOwn(eq(target), anyList())).thenAnswer(call -> {
            List<InlineCommentWriter.OwnedEdit> edits = call.getArgument(1);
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
        assertThat(current().getComposition().has("adopted")).isFalse();
    }

    private static WorkCopyGenerations.FoundPart part(
            String name, String nativeRef, @Nullable String threadRef, String key, int generation) {
        return new WorkCopyGenerations.FoundPart(name, nativeRef, threadRef, key, generation, null);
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
        assertThat(children().getFirst().getObservedMarker())
                .isEqualTo(DeliveryKeys.workMarker(oldLane, 5, oldKey, "summary"));
        newSender().send(workspace.getId(), feedbackId);
        assertThat(provider.summaryCreates).isZero();
    }
}
