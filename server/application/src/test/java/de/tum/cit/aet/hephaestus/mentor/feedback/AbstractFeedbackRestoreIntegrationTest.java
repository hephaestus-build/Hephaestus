package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;

import de.tum.cit.aet.hephaestus.delivery.action.ActionCheck;
import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.ActionRequest;
import de.tum.cit.aet.hephaestus.delivery.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryMarkers;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreScope;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.delivery.spi.WorkCopyGenerations;
import de.tum.cit.aet.hephaestus.delivery.spi.WorkRestoreTarget;
import de.tum.cit.aet.hephaestus.mentor.feedback.command.CardCommandSettlement;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.FeedbackSendAdapter;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.FeedbackSendService;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.parallel.Isolated;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

@Isolated("the instance has one restore barrier")
abstract class AbstractFeedbackRestoreIntegrationTest extends AbstractFeedbackDeliveryIntegrationTest {
    @Autowired
    private FeedbackRestoreLookup lookup;

    @Autowired
    private FeedbackRestoreWrites writes;

    @Autowired
    private FeedbackSendService sendService;

    protected final Map<String, Integer> observedFloors = new ConcurrentHashMap<>();
    protected final List<String> nextDeliveryKeys = new ArrayList<>();
    protected final Map<String, Integer> floors = new ConcurrentHashMap<>();
    protected final List<List<WorkCopyGenerations.FoundPart>> adoptions = new ArrayList<>();
    protected final List<DeliveryMarkers.WorkItem> reads = new ArrayList<>();
    private final Map<DeliveryMarkers.WorkItem, List<DeliveryMarkers.Marker>> history = new ConcurrentHashMap<>();
    protected @Nullable Instant held;
    protected final DeliveryMarkers markerReader = new DeliveryMarkers() {
        @Override
        public boolean reads(Class<? extends MarkerTarget> kind) {
            return kind == WorkItem.class;
        }

        @Override
        public Lookup find(long workspaceId, MarkerTarget target, String deliveryKey) {
            throw new AssertionError("The floor needs a complete target read");
        }

        @Override
        public Read read(long workspaceId, MarkerTarget target) {
            assertThat(workspaceId).isEqualTo(workspace.getId());
            var work = (WorkItem) target;
            reads.add(work);
            return new Complete(Objects.requireNonNull(history.get(work)));
        }
    };

    protected final WorkCopyGenerations generationStore = new WorkCopyGenerations() {
        @Override
        public void raiseFloor(long workspaceId, long accountId, String lane, int observedMax) {
            assertThat(workspaceId).isEqualTo(workspace.getId());
            assertThat(accountId).isEqualTo(developerId);
            observedFloors.merge(lane, observedMax, Math::max);
            floors.merge(lane, observedMax, Math::max);
        }

        @Override
        public Adoption adoptAfterRestore(
                long workspaceId, UUID actionId, long accountId, String lane, int observedMax, List<FoundPart> found) {
            adoptions.add(found);
            var row = action(actionId);
            if (row.get("ended_at") != null) return Adoption.GONE;
            if (row.get("write_started_at") != null) return Adoption.STARTED;
            jdbc.update("""
                UPDATE agent_action SET state='CANCELLED',stop_reason='SUPERSEDED',payload=NULL,ended_at=now(),updated_at=now()
                WHERE workspace_id=? AND id=?
                """, workspaceId, actionId);
            int next = floors.merge(lane, 1, Integer::sum);
            var target = reads.getLast();
            String key = deliveryKey(target.providerTarget(), FeedbackSendAction.EDIT, next);
            nextDeliveryKeys.add(key);
            UUID edit = actions.enqueue(request(next, FeedbackSendAction.EDIT, key, RestoreScope.NotNeeded.INSTANCE));
            jdbc.update("UPDATE agent_action SET next_attempt_at=now()+interval '1 hour' WHERE id=?", edit);
            return Adoption.REPLACED;
        }
    };

    @AfterEach
    void clearFixtureBarrier() {
        var start = held;
        if (start != null) jdbc.update("DELETE FROM restore_barrier WHERE held_since=?", Timestamp.from(start));
        // By owner: a send with a resolved target runs in its work-target lane, not the feedback's lane.
        jdbc.update("""
            DELETE FROM agent_action
            WHERE workspace_id=? AND starts_with(idempotency_key, ?)
            """, workspace.getId(), FeedbackSendQueue.lane(feedbackId) + ":");
    }

    protected UUID enqueue(String providerTarget, int attempt, String key) {
        return Objects.requireNonNull(new TransactionTemplate(transactionManager).execute(status -> {
            UUID id = actions.enqueue(
                    request(attempt, FeedbackSendAction.POST, key, new RestoreScope.Target(providerTarget, AT)));
            jdbc.update("""
                UPDATE agent_action SET next_attempt_at=now()+interval '1 hour',check_after=now()+interval '1 hour'
                WHERE id=? AND restore_outcome='PENDING'
                """, id);
            return id;
        }));
    }

    protected UUID enqueueAtBarrier(String target, String key, boolean lifted) {
        return Objects.requireNonNull(new TransactionTemplate(transactionManager).execute(status -> {
            barrier(lifted);
            return enqueue(target, 1, key);
        }));
    }

    protected UUID enqueueBeforeBarrier(String providerTarget, boolean started, String key) {
        return Objects.requireNonNull(new TransactionTemplate(transactionManager).execute(status -> {
            UUID id = actions.enqueueNew(
                            request(1, FeedbackSendAction.POST, key, new RestoreScope.Target(providerTarget, AT)),
                            Duration.ofHours(1))
                    .orElseThrow();
            if (started) {
                jdbc.update("""
                    UPDATE agent_action SET state='EXECUTING',attempts=1,lease_epoch=1,
                      leased_until=now()+interval '1 hour' WHERE id=?
                    """, id);
                jdbc.update("UPDATE agent_action SET write_started_at=now() WHERE id=?", id);
            }
            return id;
        }));
    }

    protected void markPending(UUID id) {
        jdbc.update("""
            UPDATE agent_action SET restore_outcome='PENDING',restore_barrier_at=?,check_after=now()+interval '1 hour'
            WHERE id=? AND workspace_id=?
            """, Timestamp.from(Objects.requireNonNull(held)), id, workspace.getId());
    }

    protected void barrier(boolean lifted) {
        Instant start = Instant.now().truncatedTo(ChronoUnit.MICROS);
        jdbc.update("""
            INSERT INTO restore_barrier(id,held_since,lifted_at,lift_counts)
            VALUES (1,?,?,CAST(? AS jsonb))
            """, Timestamp.from(start), lifted ? Timestamp.from(start) : null, lifted ? "{}" : null);
        held = start;
    }

    protected void markHistory(String providerTarget, List<DeliveryMarkers.Marker> markers) {
        history.put(new DeliveryMarkers.WorkItem(providerTarget), markers);
    }

    protected Runnable settle(UUID id, Runnable beforeFollowUp) {
        return settle(id, markerReader, beforeFollowUp);
    }

    protected Runnable settle(UUID id, DeliveryMarkers reader, Runnable beforeFollowUp) {
        var stored = action(id);
        assertThat(stored).containsEntry("restore_outcome", "PENDING");
        String key = Objects.requireNonNull((String) stored.get("delivery_key"));
        UUID token = UUID.randomUUID();
        jdbc.update("""
            UPDATE agent_action SET check_token=?,check_leased_until=now()+interval '1 hour' WHERE id=?
            """, token, id);
        var action = new ActionCheck(
                id,
                workspace.getId(),
                ActionKind.DELIVER_FEEDBACK,
                Objects.requireNonNull((String) stored.get("idempotency_key")),
                key,
                // The action's own payload, as a restore check reads it: a reconciling send names its uncertain write.
                mapper.readTree(Objects.requireNonNull(
                        jdbc.queryForObject("SELECT payload::text FROM agent_action WHERE id=?", String.class, id))),
                null,
                null,
                Objects.requireNonNull(held));
        var restore = new FeedbackRestoreCheck(lookup, List.of(reader), Optional.of(generationStore), writes);
        var adapter = new FeedbackSendAdapter(
                ActionKind.DELIVER_FEEDBACK,
                sendService,
                transactions,
                context.getBean(CardCommandSettlement.class),
                restore);
        return ActionTestSupport.restoreCheck(context, adapter, action, token, beforeFollowUp);
    }

    protected Map<String, @Nullable Object> action(UUID id) {
        return jdbc.queryForMap("SELECT * FROM agent_action WHERE id=? AND workspace_id=?", id, workspace.getId());
    }

    protected DeliveryMarkers.Marker marker(String target, String key, int generation, String part) {
        return new DeliveryMarkers.Marker(
                key,
                "ref-" + key + "-" + part,
                part.startsWith("line-") ? "discussion-" + part : null,
                lane(target),
                generation,
                part,
                null,
                List.of(),
                false);
    }

    protected String deliveryKey(String target, FeedbackSendAction intent, int generation) {
        var work = new WorkCopyDelivery(workspace.getId(), target, developerId);
        return work.key(intent, basis.findProblemIds(workspace.getId(), feedbackId), generation);
    }

    protected String lane(String target) {
        return DeliveryKeys.copyLane(workspace.getId(), target, developerId, "package");
    }

    protected void assertRead(String target) {
        assertThat(jdbc.queryForObject(
                        """
                        SELECT count(*) FROM restore_target_read WHERE workspace_id=? AND provider_target=? AND barrier_held_since=?
                        """, Long.class, workspace.getId(), target, Timestamp.from(Objects.requireNonNull(held))))
                .isEqualTo(1L);
    }

    protected void keepCopiesWithoutTheirOriginalSend(String target, boolean note) {
        doReturn(Optional.of(new WorkRestoreTarget.Target(target, itemId, null, AT)))
                .when(restoreTargets)
                .restoreTarget(workspace.getId(), itemId);
        prepare(note);
        // By owner: the seal send runs in its work-target lane, not the feedback's lane.
        jdbc.update(
                "DELETE FROM agent_action WHERE workspace_id=? AND starts_with(idempotency_key, ?)",
                workspace.getId(),
                FeedbackSendQueue.lane(feedbackId) + ":");
    }

    private ActionRequest request(int generation, FeedbackSendAction intent, String key, RestoreScope scope) {
        return new ActionRequest(
                FeedbackSendQueue.kindOf(intent),
                workspace.getId(),
                FeedbackSendQueue.lane(feedbackId),
                FeedbackSendQueue.lane(feedbackId) + ":" + generation + ":" + intent.name(),
                key,
                mapper.createObjectNode().put("feedbackId", feedbackId.toString()),
                developerId,
                8,
                null,
                null,
                scope);
    }
}
