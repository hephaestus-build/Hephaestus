package de.tum.cit.aet.hephaestus.operations.productfeedback;

import de.tum.cit.aet.hephaestus.context.commands.action.IssueRemovals;
import de.tum.cit.aet.hephaestus.notifications.delivery.reports.ProductFeedbackNotificationQuery;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@WorkspaceAgnostic("Instance administrators receive notifications for the instance-wide product-feedback inbox")
class ProductFeedbackNotificationQueryService implements ProductFeedbackNotificationQuery {
    private final ProductFeedbackRepository feedback;
    private final IssueRemovals removals;
    private final ReportIssues reports;

    @Override
    @Transactional(readOnly = true)
    public boolean exists(UUID feedbackId) {
        return feedback.existsById(feedbackId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<String> waitingCleanupIssues(List<UUID> cleanupIds) {
        return removals.stepsAmong(cleanupIds).stream()
                .map(step -> new Step(
                        Objects.requireNonNull(reports.place(step.place()), "A removal has a place"),
                        IssueActionKeys.marker(step.key())))
                .sorted(Comparator.comparing((Step step) -> step.issue().repository())
                        .thenComparing(
                                step -> step.issue().number(), Comparator.nullsLast(Comparator.<Long>naturalOrder())))
                .map(Step::text)
                .toList();
    }

    private record Step(IssuePlace issue, UUID marker) {
        String text() {
            String url = issue.url();
            return url == null
                    ? issue.repository() + ": the issue whose body contains " + IssueRenderer.markerText(marker)
                    : url;
        }
    }
}
