package de.tum.cit.aet.hephaestus.reviews.handler;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewCompositionBasis;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationProof;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationVerificationStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.spi.OpenQuestion;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEvidence;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultExample;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.Severity;
import de.tum.cit.aet.hephaestus.reviews.spi.StateBasis;
import de.tum.cit.aet.hephaestus.reviews.spi.WorkflowFacts;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CitableText;
import de.tum.cit.aet.hephaestus.work.evidence.capture.JobFolderIndex;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

class CompositionEvidenceTest extends BaseUnitTest {
    private static final String SOURCE = "docs.document.core";
    private static final String INDEX = SandboxLayout.PRACTICES_PREFIX + "index.json";
    private final JsonMapper mapper = new JsonMapper();
    private final ReviewCompositionBasis basis = new ReviewCompositionBasis();
    private final Instant expiry = Instant.parse("2026-10-12T10:00:00Z");
    private final UUID copy = UUID.randomUUID();

    @BeforeEach
    void capturedWork() {
        var payload = mapper.createObjectNode();
        payload.putObject("files")
                .put(SandboxLayout.MANIFEST_PATH, Base64.getEncoder().encodeToString(manifest(text("Uncited"))))
                .put("repos/private/file", "dGV4dA==");
        basis.setPayload(payload);
        basis.setCopies(mapper.createArrayNode());
        basis.setExpiresAt(expiry);
    }

    @Test
    void keepsBothAttemptsExactQuotesWhenTheLaterCaptureReusesThePath() {
        add("names", "First", copy, 0, expiry);
        var next = UUID.randomUUID();
        add("examples", "Second", next, 1, expiry.minusSeconds(30));
        add("links", "Second", next, 1, expiry);

        var files = new LinkedHashMap<String, byte[]>();
        basis.getPayload()
                .path("files")
                .properties()
                .forEach(entry -> files.put(
                        entry.getKey(),
                        Base64.getDecoder().decode(entry.getValue().asString())));
        var merged = mapper.readValue(files.get(SandboxLayout.MANIFEST_PATH), JobFolderIndex.class);
        assertThat(merged.citableTexts())
                .extracting(t -> new String(files.get(t.stagedPath()), UTF_8))
                .containsExactly("First", "Second");
        assertThat(files).doesNotContainKey("repos/private/file");
        assertThat(mapper.readTree(files.get(INDEX))
                        .valueStream()
                        .map(p -> p.path("slug").asString()))
                .containsExactly("names", "examples", "links");
        assertThat(basis.getCopies().valueStream().map(c -> c.path("copyId").asString()))
                .containsExactly(copy.toString(), next.toString());
        assertThat(basis.getExpiresAt()).isEqualTo(expiry.minusSeconds(30));
        assertThat(basis.getBasisDigest()).isEqualTo(ReviewCompositionBasis.digest(files));
    }

    @Test
    void keepsTheQuotesOfAnExampleAndAProblemFromDifferentPeople() {
        var example = citation("Example", "example");
        var problem = citation("Problem", "problem");
        var clear = new ResultCandidate(
                31,
                32,
                2,
                "docs:one",
                5L,
                ResultOutcome.MET,
                "Complete date",
                "The date includes a year.",
                new ResultEvidence(List.of(), null, null, List.of()),
                new ResultExample(example, "A complete date"),
                WorkflowFacts.empty(),
                List.of());
        var undecided = new ResultCandidate(
                31,
                32,
                2,
                "docs:one",
                6L,
                ResultOutcome.COULD_NOT_DETERMINE,
                "Which year?",
                "The year is unclear.",
                new ResultEvidence(List.of(), null, null, List.of(new OpenQuestion("Which year?", null, null))),
                null,
                WorkflowFacts.empty(),
                List.of());
        var incomplete = new ResultCandidate(
                31,
                32,
                2,
                "docs:one",
                7L,
                ResultOutcome.NOT_MET,
                "Missing date",
                "Explain the date.",
                new ResultEvidence(List.of(), null, null, List.of()),
                null,
                WorkflowFacts.empty(),
                List.of(new ProblemCandidate(
                        1,
                        null,
                        Severity.MINOR,
                        "No year",
                        "The year is missing.",
                        List.of(problem),
                        new StateBasis("The date is ambiguous."),
                        null)));
        var original = Map.of(
                SandboxLayout.MANIFEST_PATH,
                manifest(text("Example", "example"), text("Problem", "problem")),
                example.sourcePath(),
                example.quote().getBytes(UTF_8),
                problem.sourcePath(),
                problem.quote().getBytes(UTF_8));
        CompositionEvidence.add(
                mapper,
                basis,
                original,
                pinned("dates"),
                "dates",
                List.of(clear, undecided, incomplete),
                copy,
                0,
                expiry);

        var retained = mapper.readValue(
                Base64.getDecoder()
                        .decode(basis.getPayload()
                                .path("files")
                                .path(SandboxLayout.MANIFEST_PATH)
                                .asString()),
                JobFolderIndex.class);
        assertThat(retained.citableTexts())
                .extracting(CitableText::path)
                .containsExactlyInAnyOrder("example", "problem");
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing", "corrupt", "source", "path", "side", "commit", "digest"})
    void refusesToAttachAnUnverifiedTextToAnEarlierAnswer(String mismatch) {
        add("names", "First", copy, 0, expiry);
        var before = basis.getPayload().deepCopy();
        var text = text("Second");
        var original = new LinkedHashMap<String, byte[]>();
        original.put(
                SandboxLayout.MANIFEST_PATH,
                manifest(new CitableText(
                        mismatch.equals("source") ? "scm.pull-request.core" : text.source(),
                        mismatch.equals("path") ? "another" : text.path(),
                        mismatch.equals("side") ? CitationSide.OLD : text.side(),
                        mismatch.equals("commit") ? "other" : text.commit(),
                        text.stagedPath(),
                        mismatch.equals("digest") ? text("First").sha256() : text.sha256())));
        if (!mismatch.equals("missing"))
            original.put(
                    text.stagedPath(),
                    (mismatch.equals("corrupt") ? "Changed" : mismatch.equals("digest") ? "First" : "Second")
                            .getBytes(UTF_8));

        assertThatThrownBy(() -> CompositionEvidence.add(
                        mapper,
                        basis,
                        original,
                        pinned("links"),
                        "links",
                        List.of(candidate("Second")),
                        UUID.randomUUID(),
                        1,
                        expiry))
                .isInstanceOf(AdmissionConflictException.class);
        assertThat(basis.getPayload()).isEqualTo(before);
        assertThat(basis.getCopies()).hasSize(1);
    }

    private void add(String slug, String quote, UUID id, int attempt, Instant expires) {
        var text = text(quote);
        var original = Map.of(SandboxLayout.MANIFEST_PATH, manifest(text), text.stagedPath(), quote.getBytes(UTF_8));
        CompositionEvidence.add(
                mapper, basis, original, pinned(slug), slug, List.of(candidate(quote)), id, attempt, expires);
    }

    private Map<String, byte[]> pinned(String slug) {
        return Map.of(
                INDEX,
                mapper.writeValueAsBytes(List.of(Map.of("slug", slug))),
                SandboxLayout.PRACTICES_PREFIX + slug + ".md",
                slug.getBytes(UTF_8));
    }

    private byte[] manifest(CitableText... texts) {
        var snapshot = EvidenceSnapshotFixtures.snapshot(mapper, "docs.document");
        var source = EvidenceSnapshotFixtures.availableSource(snapshot, SOURCE, null);
        for (var text : texts) EvidenceSnapshotFixtures.file(snapshot, source, text.stagedPath(), text.sha256());
        snapshot.withObject("manifest").set("citableTexts", mapper.valueToTree(texts));
        return mapper.writeValueAsBytes(snapshot.path("manifest"));
    }

    private static CitableText text(String quote) {
        return text(quote, "body");
    }

    private static CitableText text(String quote, String path) {
        return new CitableText(
                SOURCE,
                path,
                CitationSide.NEW,
                null,
                "context/" + path + ".txt",
                ProvenanceDigest.sha256Hex(quote.getBytes(UTF_8)));
    }

    private static EvidenceCitation citation(String quote, String path) {
        var text = text(quote, path);
        return new EvidenceCitation(
                new SourceKind(SOURCE),
                text.stagedPath(),
                path,
                null,
                null,
                1,
                1,
                quote,
                new CitationProof(CitationVerificationStatus.VERIFIED, text.sha256(), text.sha256()),
                null);
    }

    private static ResultCandidate candidate(String quote) {
        return new ResultCandidate(
                31,
                32,
                2,
                "docs:one",
                5L,
                ResultOutcome.MET,
                "Clear statement",
                "The statement is clear.",
                new ResultEvidence(List.of(citation(quote, "body")), null, null, List.of()),
                null,
                WorkflowFacts.empty(),
                List.of());
    }
}
