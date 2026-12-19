package de.tum.cit.aet.hephaestus.reviews.practices.adapter;

import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.core.redaction.TeamRedactionLock;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.FeedbackCopyCleanupCustody;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SubmittedVersions;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The purge locks the reviews and the results before it reads and locks the feedback for the copy check, as every
 * eraser takes them. A check before the result locks would hold feedback rows while it waits for a result.
 */
@Tag("unit")
class PracticesWorkspacePurgeLockOrderTest {
    private static final long WORKSPACE = 7L;

    @Test
    void shouldCheckTheCopiesAfterTheResultLocks() {
        var rows = mock(PracticesPrivacyRepository.class);
        var custody = mock(FeedbackCopyCleanupCustody.class);
        var submitted = mock(SubmittedVersions.class);
        var feedback = List.of(UUID.randomUUID());
        when(rows.workspaceFeedbackIds(WORKSPACE)).thenReturn(feedback);

        new PracticesWorkspacePurgeAdapter(rows, custody, submitted, mock(TeamRedactionLock.class))
                .deleteWorkspaceData(WORKSPACE);

        var order = inOrder(submitted, rows, custody);
        order.verify(submitted).lockWorkspace(WORKSPACE);
        order.verify(rows).lockWorkspaceReviews(WORKSPACE);
        order.verify(rows).lockWorkspaceResults(WORKSPACE);
        order.verify(rows).workspaceFeedbackIds(WORKSPACE);
        order.verify(custody).requireAcknowledged(WORKSPACE, feedback);
        order.verify(rows).deleteWorkspaceFeedback(WORKSPACE);
    }
}
