package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.context.commands.action.ActionResult;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.context.commands.action.CheckResult;
import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyUpdateKind;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.context.commands.spi.WorkCopyGenerations;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.mentoring.privacy.adapter.PracticesPersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ExternalDelivery;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackState;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

class WorkCopyGenerationsAdapterTest extends AbstractFeedbackDeliveryIntegrationTest {
    @Autowired
    private WorkCopyGenerations generations;

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldRecoverTheAddressOfAnEarlierEditWithoutWritingTheComment(boolean deleteSupported) {
        prepare(false);
        UUID original = newestAction();
        UUID ref = UUID.randomUUID();
        String url = "https://example.test/comments/" + ref;
        String oldKey = DeliveryKeys.key(DeliveryKeys.Kind.WORK, workspace.getId(), "lost copy");
        var found = new WorkCopyGenerations.FoundPart("summary", ref.toString(), null, oldKey, 5, url);
        provider.physical.put(ref, "The newer words.");
        String originalMarker = DeliveryKeys.workMarker(lane(), 5, oldKey, "summary");
        provider.markers.put(ref, originalMarker);

        assertThat(generations.adoptAfterRestore(workspace.getId(), original, developerId, lane(), 5, List.of(found)))
                .isEqualTo(WorkCopyGenerations.Adoption.REPLACED);

        assertThat(generations.adoptAfterRestore(workspace.getId(), original, developerId, lane(), 5, List.of(found)))
                .isEqualTo(WorkCopyGenerations.Adoption.GONE);
        assertThat(newestAction()).isEqualTo(original);
        assertThat(jdbc.queryForObject("SELECT state FROM agent_action WHERE id = ?", String.class, original))
                .isEqualTo("CANCELLED");
        assertThat(children()).singleElement().satisfies(copy -> {
            assertThat(copy.getExternalRef()).isNull();
            assertThat(copy.getEditedRef()).isEqualTo(ref.toString());
            assertThat(copy.getEditedUrl()).isEqualTo(url);
            assertThat(copy.getState()).isEqualTo(FeedbackCopyState.WITHHELD);
        });
        assertThat(current().getDeliveredAt()).isNull();
        assertThat(provider.physical).containsEntry(ref, "The newer words.");
        assertThat(provider.summaryCreates).isZero();
        assertThat(provider.updates).isZero();
        // An export and an erasure read each store in the organization.
        var store = context.getBean(PracticesPersonDataCatalog.class).contributors().stream()
                .filter(contributor -> contributor.store().equals("feedback_copy"))
                .findFirst()
                .orElseThrow();
        var scope = new PersonScope(developerId, List.of(), List.of());
        List<ExternalDelivery> places = fixtureSql.read(rows -> store.externalDeliveries(store.select(scope)));
        assertThat(places).containsExactly(new ExternalDelivery(workspace.getId(), url));
        var removal = context.getBean(CommentRemoval.class);
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            removal.lock(workspace.getId(), feedbackId, developerId);
            removal.ask(workspace.getId(), feedbackId, developerId);
        });
        if (!deleteSupported) provider.deletion = CopyUpdateKind.UNSUPPORTED;
        newSender().send(workspace.getId(), feedbackId);

        if (deleteSupported) {
            assertThat(provider.physical).doesNotContainKey(ref);
        } else {
            assertThat(provider.physical).containsEntry(ref, "This feedback was withdrawn.");
            assertThat(provider.markers).containsEntry(ref, originalMarker);
        }
    }

    @Test
    void shouldLeaveAFoundCommentWithAnotherKeyWhenOnlyAMarkHoldsItBack() {
        prepare(false);
        UUID ref = UUID.randomUUID();
        String key = DeliveryKeys.key(DeliveryKeys.Kind.WORK, workspace.getId(), "another post");
        var found = new WorkCopyGenerations.FoundPart("summary", ref.toString(), null, key, 5, null);
        provider.physical.put(ref, "The other comment.");
        assertThat(generations.adoptAfterRestore(
                        workspace.getId(), newestAction(), developerId, lane(), 5, List.of(found)))
                .isEqualTo(WorkCopyGenerations.Adoption.REPLACED);

        mark(supportingCheck.getId());
        newSender().send(workspace.getId(), feedbackId);

        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.WITHHELD);
        assertThat(provider.physical).containsKey(ref);
    }

    @Test
    void shouldLeaveAFoundCommentWithTheFeedbackThatAlreadyRecordsIt() {
        prepare(false);
        UUID action = newestAction();
        UUID ref = UUID.randomUUID();
        var other = onAnotherReview(FeedbackState.DELIVERED);
        var recorded = summary(other, FeedbackCopyState.POSTED, null, ref.toString());
        String key = DeliveryKeys.key(DeliveryKeys.Kind.WORK, workspace.getId(), "known copy");
        var found = new WorkCopyGenerations.FoundPart("summary", ref.toString(), null, key, 5, null);
        provider.physical.put(ref, "The other comment.");

        assertThat(generations.adoptAfterRestore(workspace.getId(), action, developerId, lane(), 5, List.of(found)))
                .isEqualTo(WorkCopyGenerations.Adoption.REPLACED);

        assertThat(children().getFirst().getExternalRef()).isNull();
        assertThat(copies.findById(recorded.getId()).orElseThrow().getExternalRef())
                .isEqualTo(ref.toString());
        assertThat(provider.physical).containsEntry(ref, "The other comment.");
        assertThat(provider.summaryCreates).isZero();
        assertThat(provider.updates).isZero();
    }

    /**
     * As {@link #shouldRecoverTheAddressOfAnEarlierEditWithoutWritingTheComment}, where the removal deletes the
     * comment. Here another feedback records the comment after the check, before or after the person asks.
     */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldNotRemoveAFoundCommentThatAnotherFeedbackRecordsLater(boolean askedFirst) {
        prepare(false);
        UUID original = newestAction();
        UUID ref = UUID.randomUUID();
        String oldKey = DeliveryKeys.key(DeliveryKeys.Kind.WORK, workspace.getId(), "lost copy");
        var found = new WorkCopyGenerations.FoundPart("summary", ref.toString(), null, oldKey, 5, null);
        provider.physical.put(ref, "The other comment.");
        provider.markers.put(ref, DeliveryKeys.workMarker(lane(), 5, oldKey, "summary"));
        assertThat(generations.adoptAfterRestore(workspace.getId(), original, developerId, lane(), 5, List.of(found)))
                .isEqualTo(WorkCopyGenerations.Adoption.REPLACED);
        assertThat(generations.adoptAfterRestore(workspace.getId(), original, developerId, lane(), 5, List.of(found)))
                .isEqualTo(WorkCopyGenerations.Adoption.GONE);

        if (askedFirst) askToRemove();
        summary(onAnotherReview(FeedbackState.DELIVERED), FeedbackCopyState.POSTED, null, ref.toString());
        if (!askedFirst) askToRemove();
        newSender().send(workspace.getId(), feedbackId);

        assertThat(provider.physical).containsEntry(ref, "The other comment.");
    }

    private void askToRemove() {
        var removal = context.getBean(CommentRemoval.class);
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            removal.lock(workspace.getId(), feedbackId, developerId);
            removal.ask(workspace.getId(), feedbackId, developerId);
        });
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
                        Objects.requireNonNull(children().getFirst().getObservedMarker())))
                .hasValueSatisfying(marker -> assertThat(marker.gen()).isEqualTo(5));
    }

    @Test
    void shouldQueueTheRemovalAskedWhileTheRestoreCheckReads() {
        prepare(false);
        UUID action = newestAction();
        UUID ref = UUID.randomUUID();
        String key = DeliveryKeys.key(DeliveryKeys.Kind.WORK, workspace.getId(), "unrecorded comment");
        var found = new WorkCopyGenerations.FoundPart("summary", ref.toString(), null, key, 5, null);
        provider.physical.put(ref, "The comment");
        new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> context.getBean(CommentWishes.class)
                        .askRemoval(current(), List.of(children().getFirst().getId())));

        assertThat(generations.adoptAfterRestore(workspace.getId(), action, developerId, lane(), 5, List.of(found)))
                .isEqualTo(WorkCopyGenerations.Adoption.REPLACED);

        assertThat(jdbc.queryForObject("SELECT operation FROM agent_action WHERE id = ?", String.class, newestAction()))
                .isEqualTo("RETRACT");
        assertThat(children().getFirst().getExternalRef()).isNull();
        newSender().send(workspace.getId(), feedbackId);
        assertThat(provider.physical).doesNotContainKey(ref);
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
    void endsThePlannedCopiesWhenARestoreCheckProvesOnlyAnEarlierWrite() {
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
        assertThat(children()).hasSize(2).allSatisfy(copy -> {
            assertThat(copy.getState()).isEqualTo(FeedbackCopyState.WITHHELD);
            assertThat(copy.getStopReason()).isEqualTo(FeedbackStopReason.DEADLINE_PASSED);
        });
        assertThat(current().getState()).isEqualTo(FeedbackState.WITHHELD);
        // The check read only the earlier write. No send posts the planned copies any more.
        assertThat(newestAction()).isEqualTo(attempt.id());
        newSender().send(workspace.getId(), feedbackId);
        assertThat(provider.summaryCreates).isZero();
        assertThat(provider.noteCreates).isZero();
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
        assertThat(newestAction()).isEqualTo(original);
        assertThat(children().getFirst().getObservedMarker())
                .isEqualTo(DeliveryKeys.workMarker(oldLane, 5, oldKey, "summary"));
        newSender().send(workspace.getId(), feedbackId);
        assertThat(provider.summaryCreates).isZero();
    }
}
