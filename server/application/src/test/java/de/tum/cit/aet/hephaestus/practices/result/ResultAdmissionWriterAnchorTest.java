package de.tum.cit.aet.hephaestus.practices.result;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.evidence.ElementAnchor;
import de.tum.cit.aet.hephaestus.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.practices.result.dto.ElementAnchorDTO;
import de.tum.cit.aet.hephaestus.practices.result.dto.EvidenceCitationDTO;
import de.tum.cit.aet.hephaestus.practices.spi.CitationProof;
import de.tum.cit.aet.hephaestus.practices.spi.CitationVerificationStatus;
import de.tum.cit.aet.hephaestus.practices.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.practices.spi.HostCoverage;
import de.tum.cit.aet.hephaestus.practices.spi.OpenQuestion;
import de.tum.cit.aet.hephaestus.practices.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.practices.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.practices.spi.ResultEvidence;
import de.tum.cit.aet.hephaestus.practices.spi.ResultExample;
import de.tum.cit.aet.hephaestus.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.practices.spi.Severity;
import de.tum.cit.aet.hephaestus.practices.spi.StateBasis;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The writer admits a citation of team work only with the element that admission named for it. */
class ResultAdmissionWriterAnchorTest extends BaseUnitTest {

    private static final SourceKind ELEMENTS = new SourceKind("team.work.elements");
    private static final ElementAnchor ANCHOR = new ElementAnchor("version", "main", "1:1", "figma.sticky", "Cup");

    @Test
    void shouldKeepTheLabelWhenReadingAnAnchorStoredBeforeTheRename() {
        var json = JsonMapper.builder().build();
        var legacy = json.readTree("""
            {"versionId":"version","snapshotKey":"main","elementId":"1:1","kind":"figma.sticky","labelAtCapture":"Cup"}
            """);

        assertThat(json.treeToValue(legacy, ElementAnchor.class)).isEqualTo(ANCHOR);
        var served = json.treeToValue(legacy, ElementAnchorDTO.class);
        assertThat(served.label()).isEqualTo("Cup");
        JsonNode stored = json.valueToTree(ANCHOR);
        assertThat(stored.path("label").asString()).isEqualTo("Cup");
        assertThat(stored.has("labelAtCapture")).isFalse();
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
        var citation = cite(new SourceKind("scm.repository.tree"), null);
        assertThat(ResultAdmissionWriter.refusal(notMet(citation))).isNull();

        var json = JsonMapper.builder().build();
        var served = json.convertValue(citation, EvidenceCitationDTO.class);
        JsonNode wire = json.valueToTree(served);
        assertThat(wire.path("anchor").isNull()).isTrue();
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
