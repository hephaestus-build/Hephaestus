package de.tum.cit.aet.hephaestus.reviews.runs.admission;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.evidence.admission.CitationVerification;
import de.tum.cit.aet.hephaestus.reviews.evidence.spi.CitationProof;
import de.tum.cit.aet.hephaestus.reviews.evidence.spi.CitationVerificationStatus;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

// These fixtures support downstream authorization tests; admission tests must verify real captured bytes.
public final class AdmittedResultFixtures {
    private AdmittedResultFixtures() {}

    public static JsonNode evidence(String sourceKind) {
        return evidence(sourceKind, "context/evidence.txt", "evidence.txt", "verified quote");
    }

    public static JsonNode evidence(String sourceKind, String sourcePath, String path, String quote) {
        var evidence = new JsonMapper().createObjectNode();
        evidence.putArray("openQuestions");
        var citation = evidence.putArray("citations")
                .addObject()
                .put("sourceKind", sourceKind)
                .put("sourcePath", sourcePath)
                .put("path", path)
                .put("startLine", 1)
                .put("endLine", 1)
                .put("quote", quote);
        citation.putObject("verification")
                .put("status", "VERIFIED")
                .put("itemSha256", "a".repeat(64))
                .put("quoteSha256", CitationVerification.quoteDigest(quote));
        return evidence;
    }

    /** A verified quote of {@code sourceKind}, for a result that a test stores or offers for admission. */
    public static EvidenceCitation citation(String sourceKind) {
        return citation(sourceKind, "verified quote");
    }

    public static EvidenceCitation citation(String sourceKind, String quote) {
        return new EvidenceCitation(
                new SourceKind(sourceKind),
                "context/evidence.txt",
                "evidence.txt",
                null,
                null,
                1,
                1,
                quote,
                new CitationProof(
                        CitationVerificationStatus.VERIFIED, "a".repeat(64), CitationVerification.quoteDigest(quote)),
                null);
    }
}
