package de.tum.cit.aet.hephaestus.reviews.checks;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckCandidate;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.reviews.evidence.EvidenceRepository;
import de.tum.cit.aet.hephaestus.reviews.findings.CheckProofMapper;
import de.tum.cit.aet.hephaestus.reviews.findings.FindingRepository;
import de.tum.cit.aet.hephaestus.reviews.findings.ProblemRecords;
import de.tum.cit.aet.hephaestus.reviews.findings.ProblemRepository;
import de.tum.cit.aet.hephaestus.reviews.findings.model.Finding;
import de.tum.cit.aet.hephaestus.reviews.findings.model.Problem;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Stores what a workflow concluded as its rows, for a test that needs a stored check and not its admission: no check,
 * no event, and no word about a problem that the answer leaves out.
 */
@TestComponent
@ConditionalOnServerRole
@RequiredArgsConstructor
public class StoredChecks {
    private final CheckRepository checks;
    private final EvidenceRepository evidence;
    private final ProblemRepository problems;
    private final FindingRepository findings;
    private final ProblemRecords records;
    private final CheckProofMapper proof;
    private final JsonMapper json;

    @Transactional
    public ReviewCheck store(
            long workspaceId,
            UUID reviewId,
            String itemKind,
            CheckCandidate answer,
            @Nullable UUID copyId,
            Instant at) {
        var checkId = UUID.randomUUID();
        var about = answer.about();
        var byKey = new HashMap<String, UUID>();
        records.ofSubject(workspaceId, answer.itemId(), answer.practiceId(), about)
                .forEach(known ->
                        byKey.put(known.problem().getKey(), known.problem().getId()));
        var seen = new HashMap<Integer, UUID>();
        var written = new ArrayList<Finding>();
        for (var problem : answer.problems()) {
            var key = key(problem);
            var id = byKey.get(key);
            if (id == null) {
                id = UUID.randomUUID();
                byKey.put(key, id);
                problems.saveAndFlush(Problem.builder()
                        .id(id)
                        .workspaceId(workspaceId)
                        .itemId(answer.itemId())
                        .practiceId(answer.practiceId())
                        .aboutAccountId(about.accountId())
                        .aboutRole(about.role())
                        .key(key)
                        .build());
            }
            seen.put(problem.position(), id);
            written.add(Finding.builder()
                    .checkId(checkId)
                    .problemId(id)
                    .workspaceId(workspaceId)
                    .position(problem.position())
                    .severity(problem.severity())
                    .statement(problem.summary())
                    .explanation(problem.explanation())
                    .basis(json.valueToTree(problem.basis()))
                    .nextStep(problem.nextStep())
                    .build());
        }
        var rows = proof.rows(workspaceId, checkId, answer, seen);
        var check = checks.saveAndFlush(ReviewCheck.builder()
                .id(checkId)
                .workspaceId(workspaceId)
                .reviewId(reviewId)
                .practiceId(answer.practiceId())
                .practiceVersionId(answer.practiceVersionId())
                .itemId(answer.itemId())
                .itemKind(itemKind)
                .revision(answer.revision())
                .aboutAccountId(about.accountId())
                .aboutRole(about.role())
                .outcome(answer.outcome())
                .summary(answer.summary())
                .explanation(answer.explanation())
                .warrants(rows.warrants())
                .exampleNote(rows.exampleNote())
                .evidenceCopyId(copyId)
                .facts(answer.facts() == null ? null : json.valueToTree(answer.facts()))
                .recordedSourceKinds(answer.sourceKinds().stream().sorted().toArray(String[]::new))
                .recordedAt(at)
                .build());
        findings.saveAllAndFlush(written);
        evidence.saveAllAndFlush(rows.evidence());
        return check;
    }

    private static String key(ProblemCandidate problem) {
        return CheckProofMapper.CHOSEN_KEY + (problem.key() == null ? "problem-" + problem.position() : problem.key());
    }
}
