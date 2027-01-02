package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.About;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckCandidate;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckEvidence;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.IntroducedBasis;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.Severity;
import de.tum.cit.aet.hephaestus.reviews.evidence.spi.CitationProof;
import de.tum.cit.aet.hephaestus.reviews.evidence.spi.CitationVerificationStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.report.TrialReport;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.WorkflowFacts;
import java.util.List;

/** A trial report with words, a problem and a quote to remove when access ends. */
public final class TrialReports {
    private TrialReports() {}

    public static TrialReport withProblem(ReviewIntegrationData.Scenario scenario, String revision) {
        var source = new SourceKind("scm.pull-request.diff");
        var digest = CanonicalDigest.sha256Hex("changed();");
        var citation = new EvidenceCitation(
                source,
                "inputs/sources/scm/diff.patch",
                "src/Main.java",
                CitationSide.NEW,
                "commit-1",
                1,
                1,
                "changed();",
                new CitationProof(CitationVerificationStatus.VERIFIED, digest, digest),
                null);
        var problem = new ProblemCandidate(
                0,
                "problem-1",
                Severity.MAJOR,
                "Check the changed branch",
                "The captured change introduces the problem.",
                List.of(citation),
                new IntroducedBasis(0, "The problem is introduced here."),
                "Correct the changed branch.");
        return TrialReport.empty()
                .with(new CheckCandidate(
                        scenario.practice().id(),
                        scenario.practice().versionId(),
                        scenario.item().getId(),
                        revision,
                        About.WORK,
                        CheckOutcome.NOT_MET,
                        "Recorded check",
                        "The captured work supports this check.",
                        new CheckEvidence(List.of(citation), null, null, List.of()),
                        null,
                        WorkflowFacts.empty(),
                        List.of(problem)));
    }
}
