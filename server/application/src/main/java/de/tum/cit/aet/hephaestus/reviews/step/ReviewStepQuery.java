package de.tum.cit.aet.hephaestus.reviews.step;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeWorkflows;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.spi.WorkflowInvocation;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepRepository.Row;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * What others read of a review's steps. Staging asks whether a step checked a practice. Staff of the workspace read them all. When the review is about a person's own work, it keeps
 * from them the contents, the error and the start of a step, and the digests that are made from the contents: a round of
 * a loop has a number there. The caller has admitted the reader to the review.
 */
@Service
@OwnerScope.StoredOwnerOperation
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ReviewStepQuery {
    private static final Pattern ROUND = Pattern.compile("\\[([0-9a-f]{32})]");

    private final ReviewStepRepository steps;
    private final OwnerScope owners;
    private final PracticeWorkflows workflows;
    private final JsonMapper json;

    /** Every try of every step, in the order in which they began, without their contents. */
    public List<ReviewStepView> ofReview(long workspaceId, UUID reviewId) {
        return read(workspaceId, reviewId, null);
    }

    /** One try with its contents. */
    public Optional<ReviewStepView> one(long workspaceId, UUID reviewId, UUID stepId) {
        return read(workspaceId, reviewId, stepId).stream().findFirst();
    }

    /**
     * Whether an agent step of this run checked the practice and ended well for the job, on the copy of the work that
     * the job has now. Another run of the review can check another practice with the same check of the package.
     */
    public boolean checked(ReviewJob job, WorkflowInvocation run, String path, long practiceVersionId) {
        var practice = workflows
                .pinned(job.getWorkspaceId(), Set.of(practiceVersionId))
                .get(practiceVersionId);
        UUID copy = job.getEvidenceCopyId();
        if (practice == null
                || copy == null
                || ReviewStepPath.parse(path)
                        .filter(parsed -> parsed.isRoundOf(practice.practiceKey())
                                && parsed.root()
                                        .equals(ReviewStepPath.root(
                                                practice.workflow().key(), run.identity())))
                        .isEmpty()) return false;
        owners.ofWorkspaceJob(job.getWorkspaceId());
        return steps.findSuccesses(job.getWorkspaceId(), job.getId(), copy, new String[] {path}).stream()
                .anyMatch(step -> step.getKind().equals(ReviewStepKind.AGENT.name())
                        && step.getWorkflowDigest().equals(practice.workflow().digest()));
    }

    private List<ReviewStepView> read(long workspaceId, UUID reviewId, @Nullable UUID stepId) {
        owners.ofWorkspaceJob(workspaceId);
        var rows = steps.findSteps(workspaceId, reviewId, stepId);
        var rounds = new HashMap<String, Integer>();
        if (rows.stream().anyMatch(Row::getPersonal)) {
            // The numbers come from all steps, so that one step has the same place as in the list.
            var all = stepId == null ? rows : steps.findSteps(workspaceId, reviewId, null);
            all.forEach(row -> numbered(row.getPath(), rounds));
        }
        return rows.stream().map(row -> view(row, rounds)).toList();
    }

    /** The path with the number of each round in place of the digest of its key. */
    private static String numbered(String path, Map<String, Integer> rounds) {
        return ROUND.matcher(path).replaceAll(round -> {
            Integer next = rounds.size() + 1;
            Integer known = rounds.putIfAbsent(round.group(1), next);
            return "[" + (known == null ? next : known) + "]";
        });
    }

    private ReviewStepView view(Row row, Map<String, Integer> rounds) {
        boolean personal = row.getPersonal();
        UnaryOperator<String> place = path -> personal ? numbered(path, rounds) : path;
        String parentPath = row.getParentPath();
        String reason = row.getReason();
        String text = personal ? null : row.getContent();
        JsonNode content = text == null ? JsonNodeFactory.instance.missingNode() : json.readTree(text);
        return new ReviewStepView(
                row.getId(),
                row.getJobId(),
                place.apply(row.getPath()),
                parentPath == null ? null : place.apply(parentPath),
                row.getName(),
                ReviewStepKind.valueOf(row.getKind()),
                row.getTryNumber(),
                row.getJobAttempt(),
                row.getEvidenceCopyId(),
                row.getWorkflowDigest(),
                personal ? null : row.getOutputDigest(),
                Stream.of(row.getDependsOn()).map(place).toList(),
                ReviewStepView.State.valueOf(row.getStatus()),
                reason == null ? null : ReviewStepReason.valueOf(reason),
                personal ? null : row.getStartedAt(),
                row.getEndedAt(),
                content(row),
                content.path("key").asString(null),
                content.has("output") ? content.get("output") : null,
                content.path("error").asString(null));
    }

    private static ReviewStepView.Content content(Row row) {
        if (row.getContentBytes() == 0) return ReviewStepView.Content.NONE;
        if (!row.getContentStored()) return ReviewStepView.Content.EXPIRED;
        return row.getPersonal() ? ReviewStepView.Content.HIDDEN : ReviewStepView.Content.STORED;
    }
}
