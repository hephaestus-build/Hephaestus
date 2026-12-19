package de.tum.cit.aet.hephaestus.reviews.practices.review.admission;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.reviews.agent.handler.AdmittedResultFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

class CitationVerificationTest extends BaseUnitTest {
    @ParameterizedTest
    @ValueSource(strings = {"itemSha256", "quoteSha256"})
    void shouldRequireBothDigestsOnEveryCitation(String digest) {
        var citations = (ArrayNode)
                AdmittedResultFixtures.evidence("docs.document.core").path("citations");
        var invalid = (ObjectNode) citations.get(0).deepCopy();
        ((ObjectNode) invalid.path("verification")).put(digest, "A".repeat(64));
        citations.add(invalid);
        assertThat(CitationVerification.isVerified(citations)).isFalse();
    }

    @Test
    void shouldRefuseMissingOrUnencodableQuotesAndEmptyProof() {
        var citations = (ArrayNode)
                AdmittedResultFixtures.evidence("docs.document.core").path("citations");
        var citation = (ObjectNode) citations.get(0);
        citation.remove("quote");
        assertThat(CitationVerification.isVerified(citations)).isFalse();
        citation.put("quote", String.valueOf((char) 0xd800));
        assertThat(CitationVerification.isVerified(citations)).isFalse();
        assertThat(CitationVerification.isVerified(citation)).isFalse();
        assertThat(CitationVerification.isVerified(citations.removeAll())).isFalse();
    }

    @Test
    void rejectsUnpairedSurrogatesRatherThanHashingReplacementBytes() {
        assertThatThrownBy(() -> CitationVerification.quoteDigest(String.valueOf((char) 0xd800)))
                .isInstanceOf(JobDeliveryException.class);
    }

    @Test
    void retainedProofDoesNotDependOnARuntimeJobOrAttempt() {
        var evidence = AdmittedResultFixtures.evidence("docs.document.core");
        assertThat(CitationVerification.isVerified(evidence.path("citations"))).isTrue();
        var proof = evidence.path("citations").get(0).path("verification");
        assertThat(proof.has("jobId")).isFalse();
        assertThat(proof.has("attempt")).isFalse();
    }

    @Test
    void refusesMissingOrChangedQuoteProof() {
        var evidence = AdmittedResultFixtures.evidence("docs.document.core");
        var citation = (ObjectNode) evidence.path("citations").get(0);
        citation.put("quote", "different words");
        assertThat(CitationVerification.isVerified(evidence.path("citations"))).isFalse();
        citation.remove("verification");
        assertThat(CitationVerification.isVerified(evidence.path("citations"))).isFalse();
    }
}
