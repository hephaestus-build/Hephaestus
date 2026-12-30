package de.tum.cit.aet.hephaestus.reviews.review.schedule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auditlog.AuditLog;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.review.schedule.dto.ReviewScheduleInputDTO;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewCadence;
import java.time.Clock;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class ReviewScheduleServiceTest extends BaseUnitTest {
    final ReviewScheduleRepository schedules = mock(ReviewScheduleRepository.class);
    final ReviewBatchService batches = mock(ReviewBatchService.class);
    final ProductReferenceQuery references = mock(ProductReferenceQuery.class);
    final AuditLog audit = mock(AuditLog.class);
    final ReviewScheduleService service = new ReviewScheduleService(
            schedules,
            batches,
            references,
            audit,
            Clock.systemUTC(),
            mock(ReviewBatchRepository.class));
    final WorkspaceContext context = new WorkspaceContext(1L, "ws", "Workspace", AccountType.ORG, null, Set.of());

    @Test
    void datedWorkRequiresALookbackWithinTheCadence() {
        assertThatThrownBy(() -> service.create(
                        context, new ReviewScheduleInputDTO("scm.pull_request", ReviewCadence.DAILY, 0, true)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.create(
                        context, new ReviewScheduleInputDTO("scm.pull_request", ReviewCadence.DAILY, 3, true)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.create(
                        context, new ReviewScheduleInputDTO("scm.issue", ReviewCadence.WEEKLY, 8, true)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void staleEnabledUpdateDoesNotChangeSchedule() {
        var s = ReviewSchedule.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .kind("scm.pull_request")
                .version(2)
                .enabled(true)
                .build();
        when(schedules.findByIdAndWorkspaceId(s.getId(), 1)).thenReturn(Optional.of(s));
        assertThatThrownBy(() -> service.enabled(context, s.getId(), false, EntityTagPrecondition.parse("\"1\"")))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(s.isEnabled()).isTrue();
    }

    @Test
    void foreignScheduleIsNotFound() {
        var id = UUID.randomUUID();
        when(schedules.findByIdAndWorkspaceId(id, 1)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.require(1, id)).isInstanceOf(EntityNotFoundException.class);
    }
}
