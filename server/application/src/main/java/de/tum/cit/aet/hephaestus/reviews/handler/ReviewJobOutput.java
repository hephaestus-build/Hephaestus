package de.tum.cit.aet.hephaestus.reviews.handler;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.context.EvidenceFileReads;
import de.tum.cit.aet.hephaestus.reviews.context.RecordedManifest;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.review.admission.CapturedEvidence;
import de.tum.cit.aet.hephaestus.reviews.review.admission.CapturedQuoteProbe;
import de.tum.cit.aet.hephaestus.reviews.review.admission.ReviewEvidence;
import de.tum.cit.aet.hephaestus.reviews.spi.About;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmissionReceipt;
import de.tum.cit.aet.hephaestus.reviews.spi.CapturedTextProbe;
import de.tum.cit.aet.hephaestus.reviews.spi.InapplicabilityWarrant;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEvidence;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentStore;
import de.tum.cit.aet.hephaestus.reviews.spi.WorkflowFacts;
import de.tum.cit.aet.hephaestus.work.evidence.AppliesWhenCheck;
import de.tum.cit.aet.hephaestus.work.evidence.capture.EvidenceDirectory;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Binds review admission to the running attempt and retains its decision only under the same fence. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewJobOutput {
    private final ReviewJobAssignments assignments;
    private final EvidenceFileReads files;
    private final ObjectMapper mapper;
    private final ResultStore results;

    AdmissionReceipt save(ReviewJob job, List<ResultCandidate> candidates, CapturedTextProbe captured) {
        return results.admit(
                job.getWorkspaceId(), job.getReviewId(), job.getId(), job.getAttempt(), candidates, captured);
    }

    static String detail(String message) {
        int max = ReviewAssignmentStore.MAX_WITHHOLDING_DETAIL;
        if (message.length() <= max) return message;
        int end = max - 1;
        if (Character.isHighSurrogate(message.charAt(end - 1))) end--;
        return message.substring(0, end) + "…";
    }

    public void applicability(ReviewJob job) {
        var applicability =
                Objects.requireNonNull(job.getCapture()).path("readiness").path("applicability");
        if (applicability.isEmpty()) return;
        var admitted = new ArrayList<ResultCandidate>();
        for (var assignment : assignments.load(job)) {
            var recorded = applicability.path(assignment.practiceSlug());
            if (!recorded.path("absent").asBoolean(false)) continue;
            var check = mapper.treeToValue(recorded, AppliesWhenCheck.class);
            // As a run does: a practice about a role gives one result for each holder of that role.
            var role = assignment.practice().about();
            var subjects = new ArrayList<About>();
            if (role != null) for (long person : assignment.people()) subjects.add(About.account(person, role.name()));
            if (subjects.isEmpty()) subjects.add(About.WORK);
            for (var about : subjects)
                admitted.add(new ResultCandidate(
                        assignment.practice().practiceId(),
                        assignment.practice().practiceVersionId(),
                        assignment.item().itemId(),
                        assignment.version().value(),
                        about,
                        ResultOutcome.DOES_NOT_APPLY,
                        "This practice does not apply",
                        check.otherwise(),
                        new ResultEvidence(
                                List.of(),
                                null,
                                new InapplicabilityWarrant(
                                        check.clauses().stream()
                                                .map(AppliesWhenCheck.Clause::readFrom)
                                                .distinct()
                                                .toList(),
                                        "At least one Applies when condition must match",
                                        check.otherwise(),
                                        null),
                                List.of()),
                        null,
                        WorkflowFacts.empty(),
                        List.of()));
        }
        if (!admitted.isEmpty()) save(job, admitted, CapturedTextProbe.NONE);
    }

    CapturedTextProbe quoteProbe(ReviewJob job, RecordedManifest selected) {
        var probe = new CapturedQuoteProbe(CapturedEvidence.of(selected.index()), new AttemptEvidence(job, files));
        return cited -> selected.incompleteChanges().contains(cited.sourceKind().value())
                ? CapturedTextProbe.Presence.UNKNOWN
                : probe.presence(cited);
    }

    public record AttemptEvidence(ReviewJob job, EvidenceFileReads files, boolean localOnly) implements ReviewEvidence {
        public AttemptEvidence(ReviewJob job, EvidenceFileReads files) {
            this(job, files, false);
        }

        @Override
        public long workspaceId() {
            return job.getWorkspaceId();
        }

        @Override
        public @Nullable JsonNode capture() {
            return job.getCapture();
        }

        @Override
        public Optional<String> readText(String path, String sha256) {
            return files.readText(job, path, sha256, localOnly);
        }

        @Override
        public EvidenceDirectory verificationDirectory() {
            return files.verificationDirectory(job, localOnly);
        }
    }
}
