package de.tum.cit.aet.hephaestus.reviews.review.admission;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.reviews.handler.RuntimeReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.scm.domain.item.ScmCitationVerifier;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.work.evidence.CapturedSource;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCapture;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureFacts;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCompleteness;
import de.tum.cit.aet.hephaestus.work.evidence.SourceContentState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CitableText;
import de.tum.cit.aet.hephaestus.work.evidence.capture.EvidenceDirectory;
import de.tum.cit.aet.hephaestus.work.evidence.capture.FolderSource;
import de.tum.cit.aet.hephaestus.work.evidence.capture.JobFolderIndex;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.registry.ScanScopes;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class AnswerCheckTest {
    private static final String BASE = "b".repeat(40);
    private static final String HEAD = "a".repeat(40);
    private final JsonMapper mapper = new JsonMapper();

    private record Examples(String question, String file, String text, List<Example> examples) {}

    private record Example(String question, String file, int line, String quote, String expected) {}

    @TempDir
    Path root;

    @Test
    void checksAnswersAgainstTheKeptFile() throws IOException {
        Examples examples;
        try (var stream = Objects.requireNonNull(getClass().getResourceAsStream("/reviews/answer-check.json"))) {
            examples = mapper.readValue(stream, Examples.class);
        }
        String text = examples.text();
        String path = examples.file();
        String commit = HEAD;
        var source = new SourceKind("scm.repository.tree");
        var catalogs = new ClasspathSourceCatalogRegistry(mapper, Clock.systemUTC());
        var contract = catalogs.current().source(source).orElseThrow();
        String digest = ProvenanceDigest.sha256Hex(text.getBytes(StandardCharsets.UTF_8));
        var file = new CapturedSource("repos/reviewed/.git/HEAD", "text/plain", digest, text.length());
        var state = new SourceCaptureState.Available(
                SourceContentState.NON_EMPTY,
                SourceCompleteness.COMPLETE,
                new SourceCaptureFacts(Instant.now(), null, null, HEAD),
                List.of());
        var manifest = new JobFolderIndex(
                catalogs.current().version(),
                catalogs.catalogDigest(),
                "scm.pull_request",
                Instant.now(),
                List.of(new SourceCapture(source, state, contract.citation(), List.of(file))),
                List.of(),
                List.of(new FolderSource(source, file)),
                List.of(new CitableText(source.value(), path, CitationSide.NEW, commit, file.path(), digest)));
        var files = mock(ReviewEvidence.class);
        when(files.workspaceId()).thenReturn(1L);

        when(files.readText(eq(file.path()), any())).thenReturn(Optional.of(text));
        when(files.verificationDirectory()).thenReturn(new EvidenceDirectory("inputs/", root));
        var assignment = new ReviewAssignmentSnapshot(
                new ReviewAssignmentId(UUID.randomUUID(), 31, 2),
                new ItemRef(1, 2, new ItemKind("scm.pull_request"), 20L, null, null),
                ScmVersion.pullRequest(BASE, HEAD, "Title", null),
                null,
                examples.question(),
                RuntimeReviewTestData.assignment(null, null).practice());

        var check = new AnswerCheck(
                new CandidateEvidenceVerifier(
                        catalogs, List.of(new ScmCitationVerifier(mapper)), new ScanScopes(List.of())),
                catalogs,
                new ItemDescriptorRegistry(List.of(new PullRequestItemDescriptor())));
        when(files.registerReadReceipts(manifest, List.of(), catalogs)).thenReturn(manifest);
        for (var example : examples.examples()) {
            var entry = new SubmittedResultDTO(
                    example.question(),
                    "2",
                    assignment.version().value(),
                    answer(example, file, source),
                    List.of(),
                    null);
            var checked = check.check(
                    new AnswerCheck.Questions(Map.of(assignment.practiceSlug(), assignment), () -> ReviewKind.ITEM),
                    new AnswerCheck.KeptVersion(files, () -> manifest),
                    entry);
            String outcome = switch (checked.decision()) {
                case AnswerCheck.Mismatch mismatch -> mismatch.name().toLowerCase(Locale.ROOT);
                case AnswerCheck.Accepted accepted -> "accepted";
                case AnswerCheck.Rejected rejected -> rejected.first().reason().wireValue();
            };
            assertThat(outcome).as("%s", example).isEqualTo(example.expected());
        }
    }

    private JsonNode answer(Example example, CapturedSource file, SourceKind source) {
        var raw = mapper.createObjectNode()
                .put("outcome", "MET")
                .put("summary", "The practice is met")
                .put("explanation", "Captured code supports the criterion");
        raw.putArray("citations")
                .addObject()
                .put("sourceKind", source.value())
                .put("sourcePath", file.path())
                .put("path", example.file())
                .put("commit", HEAD)
                .put("startLine", example.line())
                .put("endLine", example.line())
                .put("quote", example.quote());
        raw.putObject("evidence");
        raw.putObject("coverage")
                .put("source", "host")
                .put("reads", 1)
                .put("truncatedReads", 0)
                .put("failedReads", 0)
                .put("complete", true)
                .putArray("receipts");
        return raw;
    }
}
