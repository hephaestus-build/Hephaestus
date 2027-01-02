package de.tum.cit.aet.hephaestus.reviews.checks.dto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.context.entities.items.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.reviews.evidence.dto.EvidenceCitationDTO;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class CheckEvidenceDTOTest {
    private final JsonMapper json = new JsonMapper();

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "{\"citations\":[]}",
                "{\"openQuestions\":[]}",
                "{\"citations\":null,\"openQuestions\":null}"
            })
    void shouldReadMissingHistoricalListsAsEmpty(String retained) {
        var evidence = json.readValue(retained, CheckEvidenceDTO.class);
        assertThat(evidence.citations()).isEmpty();
        assertThat(evidence.openQuestions()).isEmpty();
        assertThat(evidence.search()).isNull();
        assertThat(evidence.inapplicability()).isNull();
    }

    @Test
    void shouldNeverRestoreAnOpenedPieceFromStoredCitationJson() {
        var retained = json.readValue("""
             {"sourceKind":"scm.pull-request.diff","piece":{"kind":"QUOTE","quote":"unchecked"}}
             """, EvidenceCitationDTO.class);
        assertThat(retained.piece()).isNull();
        assertThat(json.valueToTree(retained).path("piece").isNull()).isTrue();
    }

    @Test
    void retainsThePinnedRevisionAndVerifiedLocation() {
        var evidence = json.readValue("""
            {"citations":[{"sourceKind":"scm.pull-request.diff","sourcePath":"inputs/sources/scm/diff.patch","path":"src/Auth.java","side":"NEW","commit":"commit-1","startLine":10,"endLine":10,"quote":"check();","verification":null}],"search":null,"inapplicability":null}
            """, CheckEvidenceDTO.class);
        assertThat(evidence.citations()).singleElement().satisfies(c -> {
            assertThat(c.sourcePath()).isEqualTo("inputs/sources/scm/diff.patch");
            assertThat(c.commit()).isEqualTo("commit-1");
            assertThat(c.side()).isEqualTo(CitationSide.NEW);
        });
        assertThat(evidence.openQuestions()).isEmpty();
    }

    /** A removed line has no line in the new file, and "line 0" would be a wrong claim. */
    @Test
    void shouldShowNoLineForAQuoteThatHasNoneInTheFile() {
        var shown = json.readValue("""
            {"sourceKind":"scm.pull-request.diff","path":"src/Auth.java","side":"NEW","startLine":0,"endLine":0,"quote":"-check();"}
            """, EvidenceCitationDTO.class);

        assertThat(shown.path()).isEqualTo("src/Auth.java");
        assertThat(shown.startLine()).isNull();
        assertThat(shown.endLine()).isNull();
    }

    /** The digest of a short quote lets a reader try values until one fits, so the answer has none. */
    @Test
    void shouldShowAQuoteWithoutTheKeyInItAndWithoutADigestOfTheQuote() {
        var key = "glpat" + "-" + "a1B2c3D4e5F6g7H8i9J0";
        var evidence = json.readValue("""
            {"citations":[{"sourceKind":"scm.pull-request.diff","sourcePath":"diff.patch","path":"config.env","startLine":3,"endLine":3,"quote":"TOKEN=@","verification":{"status":"VERIFIED","itemSha256":"11","quoteSha256":"22"}}]}
            """.replace("@", key), CheckEvidenceDTO.class);

        var shown = json.valueToTree(evidence).path("citations").get(0);
        assertThat(shown.path("quote").asString()).isEqualTo("TOKEN=glpat-***");
        assertThat(shown.path("verification"))
                .isEqualTo(json.readTree("{\"status\":\"VERIFIED\",\"itemSha256\":\"11\"}"));
    }

    @Test
    void preservesAnUnknownArchivedSourceWithoutInventingItsQuote() {
        var evidence = json.readValue("""
            {"citations":[{"sourceKind":"legacy.source","sourcePath":null,"path":"config.env","side":null,"commit":null,"startLine":3,"endLine":3,"quote":null,"verification":null}],"search":null,"inapplicability":null,"openQuestions":[]}
            """, CheckEvidenceDTO.class);
        assertThat(evidence.citations().getFirst().quote()).isNull();
        assertThat(evidence.citations().getFirst().sourceKind()).isEqualTo("legacy.source");
    }

    @Test
    void keepsSearchAndInapplicabilityAsDifferentFacts() {
        var evidence = json.readValue("""
            {"citations":[],"search":{"consulted":["scm.pull-request.core"],"lookedFor":"test coverage","boundary":"the submitted change"},"inapplicability":{"consulted":["scm.pull-request.diff"],"prerequisite":"a database migration","ruledOutBy":"no migration file changed"},"openQuestions":[]}
            """, CheckEvidenceDTO.class);
        assertThat(evidence.search())
                .isNotNull()
                .satisfies(s -> assertThat(s.lookedFor()).isEqualTo("test coverage"));
        assertThat(evidence.inapplicability())
                .isNotNull()
                .satisfies(s -> assertThat(s.prerequisite()).isEqualTo("a database migration"));
    }

    @Test
    void retainsLocatedAndUnlocatedOpenQuestions() {
        var evidence = json.readValue("""
            {"search":null,"inapplicability":null,"openQuestions":[{"openQuestion":"where is the test?","wouldSettleIt":"the test file","citation":null},{"openQuestion":"is the flag used?","wouldSettleIt":"the configuration","citation":null}]}
            """, CheckEvidenceDTO.class);
        assertThat(evidence.citations()).isEmpty();
        assertThat(evidence.openQuestions()).hasSize(2);
        assertThat(evidence.openQuestions().getFirst().citation()).isNull();
    }

    @Test
    void refusesRetiredProofFieldNames() {
        var strict = json.rebuild()
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .build();
        assertThatThrownBy(() -> strict.readValue("""
            {"citations":[],"search":null,"inapplicability":null,"openQuestions":[],"undecidability":[]}
            """, CheckEvidenceDTO.class)).isInstanceOf(RuntimeException.class);
    }
}
