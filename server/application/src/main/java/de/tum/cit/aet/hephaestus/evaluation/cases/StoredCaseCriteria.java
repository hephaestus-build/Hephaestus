package de.tum.cit.aet.hephaestus.evaluation.cases;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.CalibrationTrials.Criterion;
import de.tum.cit.aet.hephaestus.reviews.review.CaseCriteria;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Answers Reviews, which is below Evaluation, from the stored expectations. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class StoredCaseCriteria implements CaseCriteria {
    private final Expectations expectations;

    // Automatic adoption judges every target together. A contribution-specific answer cannot stand for them all.
    @Override
    public Optional<Criterion> ofCase(long ws, UUID id) {
        var answers = expectations.ofCases(ws, List.of(id)).getOrDefault(id, List.of());
        if (answers.size() != 1) return Optional.empty();
        var answer = answers.getFirst();
        if (!answer.key().aboutWork() || answer.expected() == null) return Optional.empty();
        return Optional.of(new Criterion(
                Long.toString(answer.decidedAtVersionId()), answer.expected().name(), answer.changedAt()));
    }
}
