package de.tum.cit.aet.hephaestus.reviews.step;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.PinnedWorkflow;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeVersions;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeWorkflows;
import de.tum.cit.aet.hephaestus.practices.contract.VersionFacts;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.spi.WorkflowInvocation;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepRepository.Row;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView.CheckedPractice;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * What others read of a review's steps. Staging asks whether a step checked a practice. Staff of the workspace read them
 * all, and a person reads those of some practices: a run and a round of a loop have a number, never a digest, and a step
 * that checks a practice of the review names it. The caller has admitted the reader to the review.
 *
 * <p>These reads also return the steps of a personal review, which no staff may see. {@code ReviewStepsService} decides
 * that. Read them for a person only through it.
 */
@Service
@OwnerScope.StoredOwnerOperation
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ReviewStepQuery {
    private static final Pattern ROUND = Pattern.compile("\\[([0-9a-f]{32})]");

    private static final TypeReference<List<WorkflowInvocation>> RUNS = new TypeReference<>() {};

    private final ReviewStepRepository steps;
    private final OwnerScope owners;
    private final PracticeWorkflows workflows;
    private final PracticeVersions practices;
    private final JsonMapper json;

    /** The deciding call of a staff-readable result, if admission recorded its path. */
    public Optional<UUID> decision(long workspaceId, UUID resultId) {
        owners.ofWorkspaceJob(workspaceId);
        return steps.decision(workspaceId, resultId);
    }

    /** Every step, in the order in which they began, without their contents. */
    public List<ReviewStepView> ofReview(long workspaceId, UUID reviewId) {
        return read(workspaceId, reviewId, null, null);
    }

    /**
     * As {@link #ofReview}, but only the steps that serve these practices alone. The other steps leave no gap in the
     * numbers of the runs and rounds, and no step names one of them as its parent.
     */
    public List<ReviewStepView> ofPractices(long workspaceId, UUID reviewId, Set<String> practiceSlugs) {
        return practiceSlugs.isEmpty() ? List.of() : read(workspaceId, reviewId, null, practiceSlugs);
    }

    /** One step with its contents. */
    public Optional<ReviewStepView> one(long workspaceId, UUID reviewId, UUID stepId) {
        return read(workspaceId, reviewId, stepId, null).stream().findFirst();
    }

    /**
     * Whether a review or code decision of this run checked the practice and ended well for the job, on the copy of the work that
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
        return steps.findSuccess(job.getWorkspaceId(), job.getId(), copy, path)
                .filter(step ->
                        step.getWorkflowDigest().equals(practice.workflow().digest()))
                .filter(step -> step.getKind().equals(ReviewStepKind.AGENT.name())
                        || (step.getKind().equals(ReviewStepKind.CODE.name()) && step.getDecision()))
                .isPresent();
    }

    private List<ReviewStepView> read(
            long workspaceId, UUID reviewId, @Nullable UUID stepId, @Nullable Set<String> practiceSlugs) {
        owners.ofWorkspaceJob(workspaceId);
        var all = steps.findSteps(workspaceId, reviewId, null);
        var checks = all.isEmpty() ? List.<Check>of() : checks(workspaceId, reviewId);
        if (practiceSlugs != null)
            all = all.stream()
                    .filter(row -> serves(row.getPath(), checks, practiceSlugs))
                    .toList();
        var rows = stepId == null ? all : steps.findSteps(workspaceId, reviewId, stepId);
        // The numbers come from all steps, so that one step has the same place as in the list.
        var rounds = new HashMap<String, Integer>();
        all.forEach(row -> numbered(row.getPath(), rounds));
        var paths = all.stream().map(Row::getPath).collect(Collectors.toSet());
        return rows.stream().map(row -> view(row, paths, rounds, checks)).toList();
    }

    /**
     * The run that checks a practice, what the package calls the practice, and what the page calls it.
     *
     * @param workflow the package of the run
     * @param namesWholeRun whether every practice of the run has a check
     */
    private record Check(
            String root,
            String key,
            CheckedPractice practice,
            PinnedWorkflow.Workflow workflow,
            boolean namesWholeRun) {
        boolean isOf(ReviewStepPath path) {
            return path.root().equals(root) && path.isRoundOf(key);
        }

        boolean isInRun(String path) {
            return path.equals(root) || path.startsWith(root + "/");
        }
    }

    private List<Check> checks(long workspaceId, UUID reviewId) {
        String stored = steps.findRuns(workspaceId, reviewId);
        if (stored == null) return List.of();
        var runs = json.readValue(stored, RUNS);
        var pinned = workflows.pinned(workspaceId, steps.findPracticeVersions(workspaceId, reviewId));
        var versions = practices.versions(workspaceId, pinned.keySet());
        var named = versions.values().stream().map(VersionFacts::practiceId).collect(Collectors.toSet());
        var checks = new ArrayList<Check>();
        pinned.forEach((id, workflow) -> {
            var version = versions.get(id);
            if (version == null) return;
            String name = version.title();
            var practice = new CheckedPractice(version.practiceSlug(), name == null ? version.practiceSlug() : name);
            runs.stream()
                    .filter(run -> run.practiceIds().contains(version.practiceId()))
                    .forEach(run -> checks.add(new Check(
                            ReviewStepPath.root(workflow.workflow().key(), run.identity()),
                            workflow.practiceKey(),
                            practice,
                            workflow.workflow(),
                            named.containsAll(run.practiceIds()))));
        });
        return checks;
    }

    /** No run has two practices with one key, so the path names at most one. */
    private static @Nullable CheckedPractice practice(ReviewStepPath path, List<Check> checks) {
        return checks.stream()
                .filter(check -> check.isOf(path))
                .findFirst()
                .map(Check::practice)
                .orElse(null);
    }

    /** The words of the package for the step. The outermost step is the run itself, which has none. */
    private static @Nullable String label(ReviewStepPath path, List<Check> checks) {
        return checks.stream()
                .filter(check -> check.isInRun(path.value()) && !check.root().equals(path.value()))
                .findFirst()
                .flatMap(check -> check.workflow().steps().stream()
                        .filter(step -> step.name().equals(path.name()))
                        .findFirst())
                .map(PinnedWorkflow.Step::label)
                .orElse(null);
    }

    /**
     * Whether the step serves these practices alone: it lies in the round of one, or in no round of a practice and in a
     * run that checks no other practice. The status, the reason and the time of a step outside the rounds can come from
     * any practice of its run. If a practice of the run has no name now, nobody can tell its rounds, so no step counts.
     */
    private static boolean serves(String path, List<Check> checks, Set<String> practiceSlugs) {
        var run = checks.stream().filter(check -> check.isInRun(path)).toList();
        if (!run.stream().allMatch(Check::namesWholeRun)) return false;
        boolean inRound = false;
        for (int end = path.length(); end > 0; end = path.lastIndexOf('/', end - 1)) {
            var place = ReviewStepPath.parse(path.substring(0, end));
            for (var check : run) {
                if (place.filter(check::isOf).isEmpty()) continue;
                if (!practiceSlugs.contains(check.practice().slug())) return false;
                inRound = true;
            }
        }
        if (inRound) return true;
        return !run.isEmpty()
                && run.stream()
                        .allMatch(
                                check -> practiceSlugs.contains(check.practice().slug()));
    }

    /** The path with the number of each round in place of the digest of its key. */
    private static String numbered(String path, Map<String, Integer> rounds) {
        return ROUND.matcher(path).replaceAll(round -> {
            Integer next = rounds.size() + 1;
            Integer known = rounds.putIfAbsent(round.group(1), next);
            return "[" + (known == null ? next : known) + "]";
        });
    }

    private ReviewStepView view(Row row, Set<String> paths, Map<String, Integer> rounds, List<Check> checks) {
        var path = ReviewStepPath.parse(row.getPath()).orElseThrow();
        String parentPath = path.parent();
        String reason = row.getReason();
        var state = ReviewStepView.State.valueOf(row.getStatus());
        String text = row.getContent();
        JsonNode content = text == null ? JsonNodeFactory.instance.missingNode() : json.readTree(text);
        return new ReviewStepView(
                row.getId(),
                row.getJobId(),
                numbered(row.getPath(), rounds),
                parentPath == null || !paths.contains(parentPath) ? null : numbered(parentPath, rounds),
                path.name(),
                label(path, checks),
                ReviewStepKind.valueOf(row.getKind()),
                practice(path, checks),
                row.getJobAttempt(),
                row.getEvidenceCopyId(),
                row.getWorkflowDigest(),
                state,
                reason == null ? null : ReviewStepReason.valueOf(reason),
                row.getStartedAt(),
                row.getEndedAt(),
                content(row),
                content.path("key").asString(null),
                content.has("output") ? content.get("output") : null,
                content.path("error").asString(null));
    }

    private static ReviewStepView.Content content(Row row) {
        if (row.getContentBytes() == 0) return ReviewStepView.Content.NONE;
        if (!row.getContentStored()) return ReviewStepView.Content.EXPIRED;
        return ReviewStepView.Content.STORED;
    }
}
