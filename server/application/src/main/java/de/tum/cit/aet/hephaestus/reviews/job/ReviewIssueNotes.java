package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.evidence.UnreadIssue;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ReviewIssueNotes {
    private final ReviewRuntimeRepository runtime;

    public List<String> forReview(long workspaceId, UUID reviewId, boolean staff) {
        return runtime.unreadIssues(workspaceId, reviewId).stream()
                .map(row ->
                        new UnreadIssue(row.getReference(), UnreadIssue.Reason.valueOf(row.getReason())).note(staff))
                .distinct()
                .toList();
    }
}
