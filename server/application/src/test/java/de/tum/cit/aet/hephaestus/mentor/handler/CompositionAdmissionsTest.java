package de.tum.cit.aet.hephaestus.mentor.handler;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.mentor.context.providers.PublicHistoryContentSource;
import de.tum.cit.aet.hephaestus.mentor.handler.composition.FeedbackPackage;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultQuery;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

@Tag("unit")
class CompositionAdmissionsTest {
    @Test
    void shouldHoldTheCopyFenceBeforeLockingTheJobToPublish() {
        var receipts = mock(AttemptCopyReceipts.class);
        var admission = mock(ResultAdmissionService.class);
        var manager = mock(PlatformTransactionManager.class);
        var publication = new SimpleTransactionStatus();
        when(manager.getTransaction(any())).thenReturn(publication);
        when(receipts.indexLateRead(any(), any(), any())).thenReturn(FeedbackCompositionService.Read.none(null));
        var identity = new ResultAdmissionService.AdmissionIdentity(UUID.randomUUID(), 1L, 0, UUID.randomUUID());
        when(admission.ownedJob(identity)).thenThrow(new ResultAdmissionService.StaleAttemptException());
        var admissions = new CompositionAdmissions(
                admission,
                mock(AgentRuns.class),
                mock(ReviewJobRepository.class),
                manager,
                mock(AdmittedResultQuery.class),
                mock(ReviewJobAssignments.class),
                mock(AdmittedResultProjectionService.class),
                receipts,
                mock(PublicHistoryContentSource.class),
                mock(FeedbackCompositionService.class));
        var request = new FeedbackPackage(List.of(), List.of(), false, null, null, null);

        assertThatThrownBy(() -> admissions.publishPackage(identity, request))
                .isInstanceOf(ResultAdmissionService.StaleAttemptException.class);

        var order = inOrder(manager, receipts, admission);
        order.verify(manager).getTransaction(any());
        order.verify(receipts).holdCopyAdmission();
        order.verify(admission).ownedJob(identity);
        order.verify(manager).rollback(publication);
    }
}
