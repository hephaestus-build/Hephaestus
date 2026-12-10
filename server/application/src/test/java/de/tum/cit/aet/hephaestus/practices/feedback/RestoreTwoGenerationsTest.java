package de.tum.cit.aet.hephaestus.practices.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.core.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.core.action.DeliveryMarkers;
import de.tum.cit.aet.hephaestus.practices.adapter.PracticesPersonDataCatalog;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackSendAction;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.InvalidDataAccessApiUsageException;
import org.springframework.transaction.support.TransactionTemplate;

class RestoreTwoGenerationsTest extends AbstractFeedbackDeliveryIntegrationTest {
    @Autowired
    private WorkCopyGenerationRepository generations;

    @Autowired
    private PracticesPersonDataCatalog data;

    @Test
    void theFirstCopyAfterRestoreUsesAGenerationAboveBothProviderMarkers() {
        long workspaceId = workspace.getId();
        var source = new WorkCopyDelivery(workspaceId, "github:123#31", developerId);
        generations.raiseFloor(workspaceId, developerId, source.lane(), 2);
        generations.raiseFloor(workspaceId, developerId, source.lane(), 1);

        prepare(false);

        var marker = DeliveryKeys.workMarkerOf(
                        Objects.requireNonNull(children().getFirst().getWriteMarker()))
                .orElseThrow();
        assertThat(marker.gen()).isEqualTo(3);
        var problems = basis.findProblemIds(workspaceId, feedbackId);
        assertThat(marker.key())
                .isNotIn(
                        source.key(FeedbackSendAction.POST, problems, 1),
                        source.key(FeedbackSendAction.POST, problems, 2));
    }

    @Test
    void refusesAnExhaustedFloorAndNeverWrapsTheNextGeneration() {
        long workspaceId = workspace.getId();
        var source = new WorkCopyDelivery(workspaceId, "github:123#31", developerId);
        assertThatThrownBy(() -> generations.raiseFloor(workspaceId, developerId, source.lane(), Integer.MAX_VALUE))
                .isInstanceOf(InvalidDataAccessApiUsageException.class)
                .hasCauseInstanceOf(IllegalArgumentException.class);
        generations.raiseFloor(workspaceId, developerId, source.lane(), Integer.MAX_VALUE - 1);
        var tx = new TransactionTemplate(transactionManager);
        Integer last = tx.execute(status -> generations.next(workspaceId, developerId, source.lane()));
        assertThat(last).isEqualTo(Integer.MAX_VALUE);
        assertThatThrownBy(() -> tx.execute(status -> generations.next(workspaceId, developerId, source.lane())))
                .isInstanceOf(InvalidDataAccessApiUsageException.class)
                .hasCauseInstanceOf(IllegalStateException.class);
    }

    @Test
    void aGenerationTwoProviderDraftRaisesTheFloorToTwo() {
        long workspaceId = workspace.getId();
        var source = new WorkCopyDelivery(workspaceId, "github:123#31", developerId);
        var draft = new DeliveryMarkers.Marker(
                source.key(FeedbackSendAction.POST, List.of(), 2),
                "pending-review",
                null,
                source.lane(),
                2,
                "summary",
                null,
                List.of(),
                true);
        var read = new DeliveryMarkers.Complete(List.of(draft));

        for (var marker : read.markers()) {
            generations.raiseFloor(
                    workspaceId,
                    developerId,
                    Objects.requireNonNull(marker.lane()),
                    Objects.requireNonNull(marker.gen()));
        }

        assertThat(jdbc.queryForObject("""
                SELECT last_generation FROM work_copy_generation WHERE workspace_id = ? AND copy_lane = ?
                """, Integer.class, workspaceId, source.lane()))
                .isEqualTo(2);
        prepare(false);
        var posted = DeliveryKeys.workMarkerOf(
                        Objects.requireNonNull(children().getFirst().getWriteMarker()))
                .orElseThrow();
        assertThat(posted.gen()).isEqualTo(3);
    }

    @Test
    void accountPurgeRemovesAFloorWithNoFeedbackOrAction() {
        long workspaceId = workspace.getId();
        var source = new WorkCopyDelivery(workspaceId, "github:123#31", developerId);
        generations.raiseFloor(workspaceId, developerId, source.lane(), 2);

        data.eraseAccount(developerId);

        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM work_copy_generation WHERE workspace_id = ? AND copy_lane = ?",
                        Long.class,
                        workspaceId,
                        source.lane()))
                .isZero();
    }
}
