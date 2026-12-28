package de.tum.cit.aet.hephaestus.reviews.handler;

import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewCompositionBasis;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCapture;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CitableText;
import de.tum.cit.aet.hephaestus.work.evidence.capture.JobFolderIndex;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;

/** The exact cited bytes, independent of the Pod and of a later attempt's capture. */
final class CompositionEvidence {
    private CompositionEvidence() {}

    static void add(
            ObjectMapper mapper,
            ReviewCompositionBasis basis,
            Map<String, byte[]> original,
            Map<String, byte[]> pinned,
            String slug,
            List<ResultCandidate> results,
            UUID copy,
            int attempt,
            Instant expires) {
        var files = new TreeMap<String, byte[]>();
        basis.getPayload().path("files").properties().forEach(entry -> {
            if (!entry.getKey().startsWith("repos/"))
                files.put(
                        entry.getKey(),
                        Base64.getDecoder().decode(entry.getValue().asString()));
        });
        String index = SandboxLayout.PRACTICES_PREFIX + "index.json";
        var practices = new LinkedHashMap<String, JsonNode>();
        if (files.containsKey(index))
            mapper.readTree(files.get(index))
                    .forEach(p -> practices.put(p.path("slug").asString(), p));
        practices.put(
                slug, mapper.readTree(Objects.requireNonNull(pinned.get(index))).get(0));
        files.put(index, mapper.writeValueAsBytes(practices.values()));
        var path = SandboxLayout.PRACTICES_PREFIX + slug + ".md";
        files.put(path, Objects.requireNonNull(pinned.get(path)));
        var manifest = mapper.readValue(
                Objects.requireNonNull(original.get(SandboxLayout.MANIFEST_PATH)), JobFolderIndex.class);
        var prior =
                mapper.readValue(Objects.requireNonNull(files.get(SandboxLayout.MANIFEST_PATH)), JobFolderIndex.class);
        var texts = new ArrayList<CitableText>();
        if (!basis.getCopies().isEmpty()) texts.addAll(prior.citableTexts());
        var sources = new LinkedHashMap<String, SourceCapture>();
        prior.sources().forEach(source -> sources.put(source.kind().value(), source));
        manifest.sources().forEach(source -> sources.putIfAbsent(source.kind().value(), source));
        for (var candidate : results)
            for (var citation : citations(candidate)) {
                var text = manifest.citableTexts().stream()
                        .filter(t -> t.source().equals(citation.sourceKind().value())
                                && t.path().equals(citation.path())
                                && t.side() == Objects.requireNonNullElse(citation.side(), CitationSide.NEW)
                                && Objects.equals(t.commit(), citation.commit())
                                && t.sha256()
                                        .equals(Objects.requireNonNull(citation.verification())
                                                .itemSha256()))
                        .findFirst()
                        .orElseThrow(AdmissionConflictException::new);
                var bytes = original.get(text.stagedPath());
                if (bytes == null || !text.sha256().equals(ProvenanceDigest.sha256Hex(bytes)))
                    throw new AdmissionConflictException();
                var retained = "context/quotes/" + text.sha256() + ".txt";
                var saved = new CitableText(
                        text.source(), text.path(), text.side(), text.commit(), retained, text.sha256());
                if (!texts.contains(saved)) texts.add(saved);
                files.put(retained, bytes);
            }
        files.put(
                SandboxLayout.MANIFEST_PATH,
                mapper.writeValueAsBytes(new JobFolderIndex(
                        prior.contractVersion(),
                        prior.catalogDigest(),
                        prior.itemKind(),
                        prior.capturedAt(),
                        List.copyOf(sources.values()),
                        prior.refusals(),
                        prior.files(),
                        texts)));
        var payload = mapper.createObjectNode();
        var encoded = payload.putObject("files");
        files.forEach((name, bytes) -> encoded.put(name, Base64.getEncoder().encodeToString(bytes)));
        basis.setPayload(payload);
        basis.setBasisDigest(ReviewCompositionBasis.digest(files));
        if (expires.isBefore(basis.getExpiresAt())) basis.setExpiresAt(expires);
        var copies = mapper.createArrayNode().addAll((ArrayNode) basis.getCopies());
        if (copies.valueStream()
                .noneMatch(entry -> copy.toString().equals(entry.path("copyId").asString())))
            copies.addObject().put("copyId", copy.toString()).put("attempt", attempt);
        basis.setCopies(copies);
    }

    private static List<EvidenceCitation> citations(@Nullable ResultCandidate candidate) {
        if (candidate == null) return List.of();
        var citations = new ArrayList<>(candidate.evidence().citations());
        var example = candidate.example();
        if (example != null) citations.add(example.citation());
        candidate.evidence().openQuestions().forEach(question -> {
            var citation = question.citation();
            if (citation != null) citations.add(citation);
        });
        candidate.problems().forEach(problem -> citations.addAll(problem.citations()));
        return citations;
    }
}
