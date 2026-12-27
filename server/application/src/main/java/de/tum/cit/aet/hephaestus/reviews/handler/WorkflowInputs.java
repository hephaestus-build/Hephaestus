package de.tum.cit.aet.hephaestus.reviews.handler;

import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.PinnedWorkflow;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeWorkflows;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.WorkflowInvocation;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Stages each run of a workflow package that still has a practice to check: the files of the package and the host's
 * {@code run.json}. The folder of a run and its identity come from what the review stored, never from the practices
 * that are still open, so they are the same in each attempt.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class WorkflowInputs {
    private static final int KEY_LENGTH = 32;

    private final PracticeWorkflows workflows;
    private final JsonMapper mapper;

    /**
     * What the host needs to start one run.
     *
     * @param identity names the run in each attempt of the review
     * @param steps every step that the package can start
     */
    private record Run(
            String packageKey, String packageDigest, String identity, List<String> steps, List<Open> assignments) {}

    /**
     * @param key the only name of the assignment that the program sees
     * @param practice the key of the practice in the package
     */
    private record Open(String key, String practice, String slug) {}

    public void stage(
            Map<String, byte[]> staged, UUID jobId, ReviewSnapshot review, List<ReviewAssignmentSnapshot> ready) {
        if (review.invocations().isEmpty()) return;
        var pinned = workflows.pinned(
                review.workspaceId(),
                ready.stream()
                        .map(assignment -> assignment.practice().practiceVersionId())
                        .collect(Collectors.toSet()));
        var packages = new HashMap<Long, Map<String, String>>();
        for (int place = 0; place < review.invocations().size(); place++) {
            var invocation = review.invocations().get(place);
            var open = ready.stream()
                    .filter(assignment -> invocation
                            .practiceIds()
                            .contains(assignment.practice().practiceId()))
                    .toList();
            if (open.isEmpty()) continue;
            var folder = SandboxLayout.WORKFLOWS_PREFIX + place + "/";
            packages.computeIfAbsent(invocation.workflowId(), id -> files(review.workspaceId(), id))
                    .forEach((path, text) -> staged.put(folder + path, text.getBytes(StandardCharsets.UTF_8)));
            staged.put(
                    folder + SandboxLayout.WORKFLOW_RUN_FILENAME,
                    mapper.writeValueAsBytes(run(jobId, invocation, open, pinned)));
        }
    }

    private Map<String, String> files(long workspaceId, long workflowId) {
        var files = workflows.files(workspaceId, workflowId);
        if (files.isEmpty()) throw new IllegalStateException("The workflow package of the review is unavailable");
        return files;
    }

    private static Run run(
            UUID jobId,
            WorkflowInvocation invocation,
            List<ReviewAssignmentSnapshot> open,
            Map<Long, PinnedWorkflow> pinned) {
        var workflow =
                pinnedOf(open.getFirst(), invocation.workflowId(), pinned).workflow();
        return new Run(
                workflow.key(),
                workflow.digest(),
                sha256(invocation.workflowId() + ":"
                        + invocation.practiceIds().stream().map(String::valueOf).collect(Collectors.joining(","))),
                workflow.steps().stream().map(PinnedWorkflow.Step::name).toList(),
                open.stream()
                        .map(assignment -> new Open(
                                key(jobId, assignment),
                                pinnedOf(assignment, invocation.workflowId(), pinned)
                                        .practiceKey(),
                                assignment.practiceSlug()))
                        .toList());
    }

    private static PinnedWorkflow pinnedOf(
            ReviewAssignmentSnapshot assignment, long workflowId, Map<Long, PinnedWorkflow> pinned) {
        var found = pinned.get(assignment.practice().practiceVersionId());
        if (found == null || found.workflow().id() != workflowId)
            throw new IllegalStateException("The practice does not name the workflow package that the review stored");
        return found;
    }

    /** The key of an assignment in its job: the same in each attempt, and it tells nothing about the work. */
    private static String key(UUID jobId, ReviewAssignmentSnapshot assignment) {
        return sha256(jobId + ":" + assignment.practice().practiceId() + ":"
                        + assignment.item().itemId())
                .substring(0, KEY_LENGTH);
    }

    private static String sha256(String value) {
        return ProvenanceDigest.sha256Hex(value.getBytes(StandardCharsets.UTF_8));
    }
}
