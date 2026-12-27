package de.tum.cit.aet.hephaestus.reviews.step;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * The one read of a review's steps, for staff of its workspace. It keeps the contents, the error and the start of a step
 * from them when the review is about a person's own work. The caller has admitted the reader to the review.
 */
@Service
@OwnerScope.StoredOwnerOperation
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ReviewStepQuery {
    private final ReviewStepRepository steps;
    private final OwnerScope owners;
    private final JsonMapper json;

    /** Every try of every step, in the order in which they began, without their contents. */
    public List<ReviewStepView> ofReview(long workspaceId, UUID reviewId) {
        return read(workspaceId, reviewId, null);
    }

    /** One try with its contents. */
    public Optional<ReviewStepView> one(long workspaceId, UUID reviewId, UUID stepId) {
        return read(workspaceId, reviewId, stepId).stream().findFirst();
    }

    private List<ReviewStepView> read(long workspaceId, UUID reviewId, @Nullable UUID stepId) {
        owners.ofWorkspaceJob(workspaceId);
        return steps.findSteps(workspaceId, reviewId, stepId).stream()
                .map(this::view)
                .toList();
    }

    private ReviewStepView view(ReviewStepRepository.Row row) {
        boolean personal = row.getPersonal();
        String reason = row.getReason();
        String text = personal ? null : row.getContent();
        JsonNode content = text == null ? JsonNodeFactory.instance.missingNode() : json.readTree(text);
        return new ReviewStepView(
                row.getId(),
                row.getJobId(),
                row.getPath(),
                row.getParentPath(),
                row.getName(),
                ReviewStepKind.valueOf(row.getKind()),
                row.getTryNumber(),
                row.getJobAttempt(),
                row.getEvidenceCopyId(),
                row.getWorkflowDigest(),
                row.getOutputDigest(),
                List.of(row.getDependsOn()),
                ReviewStepView.State.valueOf(row.getStatus()),
                reason == null ? null : ReviewStepReason.valueOf(reason),
                personal ? null : row.getStartedAt(),
                row.getEndedAt(),
                content(row),
                content.path("key").asString(null),
                content.has("output") ? content.get("output") : null,
                content.path("error").asString(null));
    }

    private static ReviewStepView.Content content(ReviewStepRepository.Row row) {
        if (row.getContentBytes() == 0) return ReviewStepView.Content.NONE;
        if (!row.getContentStored()) return ReviewStepView.Content.EXPIRED;
        return row.getPersonal() ? ReviewStepView.Content.HIDDEN : ReviewStepView.Content.STORED;
    }
}
