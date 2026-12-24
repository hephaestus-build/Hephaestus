package de.tum.cit.aet.hephaestus.reviews.result;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationProof;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationVerificationStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.spi.HostCoverage;
import de.tum.cit.aet.hephaestus.reviews.spi.OpenQuestion;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEvidence;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultExample;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.Severity;
import de.tum.cit.aet.hephaestus.reviews.spi.StateBasis;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.ElementAnchor;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * What the writer refuses: an outcome whose problems do not match it, and a citation of team work without the element
 * that admission named for it.
 */
class ResultAdmissionWriterRefusalTest extends BaseUnitTest {

    private static final SourceKind ELEMENTS = new SourceKind("team.work.elements");
    private static final ElementAnchor ANCHOR = new ElementAnchor("version", "main", "1:1", "figma.sticky", "Cup");

    @ParameterizedTest
    @EnumSource(ResultOutcome.class)
    void shouldAskForProblemsExactlyWhenThePracticeIsNotMet(ResultOutcome outcome) {
        var evidence = new ResultEvidence(List.of(), null, null, List.of());
        var problems = notMet(cite(ELEMENTS, ANCHOR)).problems();
        boolean notMet = outcome == ResultOutcome.NOT_MET;

        assertThat(ResultAdmissionWriter.refusal(candidate(outcome, evidence, null, notMet ? problems : List.of())))
                .isNull();
        assertThat(ResultAdmissionWriter.refusal(candidate(outcome, evidence, null, notMet ? List.of() : problems)))
                .isEqualTo(CandidateRefusal.OUTCOME_PROBLEM_MISMATCH);
    }

    @Test
    void shouldAdmitTeamWorkWhoseEveryCitationNamesItsElement() {
        assertThat(ResultAdmissionWriter.refusal(notMet(cite(ELEMENTS, ANCHOR))))
                .isNull();
    }

    @Test
    void shouldRefuseATeamObservationWithAProblemCitationWithoutAnElement() {
        assertThat(ResultAdmissionWriter.refusal(notMet(cite(ELEMENTS, null))))
                .isEqualTo(CandidateRefusal.CITATION_ELEMENT_UNRESOLVED);
    }

    @Test
    void shouldRefuseATeamResultWhoseEvidenceExampleOrOpenQuestionCitesWithoutAnElement() {
        var anchored = cite(ELEMENTS, ANCHOR);
        var bare = cite(ELEMENTS, null);

        assertThat(ResultAdmissionWriter.refusal(met(List.of(bare), null, List.of())))
                .isEqualTo(CandidateRefusal.CITATION_ELEMENT_UNRESOLVED);
        assertThat(ResultAdmissionWriter.refusal(
                        met(List.of(anchored), new ResultExample(bare, "A good example"), List.of())))
                .isEqualTo(CandidateRefusal.CITATION_ELEMENT_UNRESOLVED);
        assertThat(ResultAdmissionWriter.refusal(
                        met(List.of(anchored), null, List.of(new OpenQuestion("Which?", "A label", bare)))))
                .isEqualTo(CandidateRefusal.CITATION_ELEMENT_UNRESOLVED);
    }

    @Test
    void shouldNotAskForAnElementOnASourceThatIsNotTeamWork() {
        assertThat(ResultAdmissionWriter.refusal(notMet(cite(new SourceKind("scm.repository.tree"), null))))
                .isNull();
    }

    private static EvidenceCitation cite(SourceKind source, @Nullable ElementAnchor anchor) {
        return new EvidenceCitation(
                source,
                "context/snapshot/main.txt",
                "context/snapshot/main.txt",
                null,
                null,
                1,
                1,
                "Return the cup",
                new CitationProof(CitationVerificationStatus.VERIFIED, "a".repeat(64), "b".repeat(64)),
                anchor);
    }

    private static ResultCandidate notMet(EvidenceCitation citation) {
        return candidate(
                ResultOutcome.NOT_MET,
                new ResultEvidence(List.of(), null, null, List.of()),
                null,
                List.of(new ProblemCandidate(
                        0,
                        null,
                        Severity.MAJOR,
                        "A problem",
                        "An explanation",
                        List.of(citation),
                        new StateBasis("The board has this problem."),
                        null)));
    }

    private static ResultCandidate met(
            List<EvidenceCitation> citations, @Nullable ResultExample example, List<OpenQuestion> questions) {
        return candidate(ResultOutcome.MET, new ResultEvidence(citations, null, null, questions), example, List.of());
    }

    private static ResultCandidate candidate(
            ResultOutcome outcome,
            ResultEvidence evidence,
            @Nullable ResultExample example,
            List<ProblemCandidate> problems) {
        return new ResultCandidate(
                1,
                1,
                2,
                "version",
                null,
                outcome,
                "Recorded result",
                "The board supports this result.",
                evidence,
                example,
                new HostCoverage(true, null, 1, 0, 0, List.of()),
                problems);
    }
}
