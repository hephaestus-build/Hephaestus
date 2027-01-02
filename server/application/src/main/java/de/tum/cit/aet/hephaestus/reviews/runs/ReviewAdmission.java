package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.reviews.checks.CriterionChecks;
import de.tum.cit.aet.hephaestus.reviews.checks.CriterionChecks.By;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers;
import de.tum.cit.aet.hephaestus.reviews.evidence.ReviewEvidence;
import de.tum.cit.aet.hephaestus.reviews.findings.FindingVersions;
import java.time.Instant;
import java.util.ArrayList;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Records the complete result in the transaction that locked the item. A failure rolls back every part. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class ReviewAdmission {
    private final ReviewRepository reviews;
    private final CriterionChecks checks;
    private final FindingVersions findings;
    private final ReviewEvidence sources;

    /** Returns whether the run missed a correction after the work changed. */
    public boolean admit(By by, RunAnswers answers, Instant at) throws IllegalArgumentException {
        var recorded = checks.record(by, answers, at);
        var evidence = new ArrayList<>(findings.record(by, answers, recorded.active(), at));
        evidence.addAll(recorded.evidence());
        sources.record(by.workspace(), evidence);
        if (!answers.answers().isEmpty()) reviews.recordFirstSeal(by.workspace(), by.review(), at);
        return recorded.askAgain();
    }
}
