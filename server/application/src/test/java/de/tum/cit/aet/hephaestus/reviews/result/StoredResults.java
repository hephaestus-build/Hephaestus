package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.model.Problem;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.model.Sighting;
import de.tum.cit.aet.hephaestus.reviews.problem.ProblemRecords;
import de.tum.cit.aet.hephaestus.reviews.problem.ProblemRepository;
import de.tum.cit.aet.hephaestus.reviews.problem.SightingRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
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
 * Stores what a workflow concluded as its rows, for a test that needs a stored result and not its admission: no check,
 * no event, and no word about a problem that the answer leaves out.
 */
@TestComponent
@ConditionalOnServerRole
@RequiredArgsConstructor
public class StoredResults {
    private final ResultRepository results;
    private final EvidenceRepository evidence;
    private final ProblemRepository problems;
    private final SightingRepository sightings;
    private final ProblemRecords records;
    private final ResultProofMapper proof;
    private final JsonMapper json;

    @Transactional
    public Result store(
            long workspaceId,
            UUID reviewId,
            String itemKind,
            ResultCandidate answer,
            @Nullable UUID copyId,
            Instant at) {
        var resultId = UUID.randomUUID();
        var about = answer.about();
        var byKey = new HashMap<String, UUID>();
        records.ofSubject(workspaceId, answer.itemId(), answer.practiceId(), about)
                .forEach(known ->
                        byKey.put(known.problem().getKey(), known.problem().getId()));
        var seen = new HashMap<Integer, UUID>();
        var written = new ArrayList<Sighting>();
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
            written.add(Sighting.builder()
                    .resultId(resultId)
                    .problemId(id)
                    .workspaceId(workspaceId)
                    .seen(true)
                    .position(problem.position())
                    .severity(problem.severity())
                    .statement(problem.summary())
                    .explanation(problem.explanation())
                    .basis(json.valueToTree(problem.basis()))
                    .nextStep(problem.nextStep())
                    .build());
        }
        var rows = proof.rows(workspaceId, resultId, answer, seen);
        var result = results.saveAndFlush(Result.builder()
                .id(resultId)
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
        sightings.saveAllAndFlush(written);
        evidence.saveAllAndFlush(rows.evidence());
        return result;
    }

    private static String key(ProblemCandidate problem) {
        return ResultProofMapper.CHOSEN_KEY
                + (problem.key() == null ? "problem-" + problem.position() : problem.key());
    }
}
