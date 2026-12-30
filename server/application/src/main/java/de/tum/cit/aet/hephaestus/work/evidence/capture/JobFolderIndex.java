package de.tum.cit.aet.hephaestus.work.evidence.capture;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCapture;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceContractVersion;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

public record JobFolderIndex(
        SourceContractVersion contractVersion,
        String catalogDigest,
        String itemKind,
        Instant capturedAt,
        List<SourceCapture> sources,
        List<WorkspaceRefusal> refusals,
        List<FolderSource> files,
        List<CitableText> citableTexts) {
    public JobFolderIndex {
        citableTexts = List.copyOf(citableTexts);
        refusals = List.copyOf(refusals);
        files = List.copyOf(files);
        var paths = new HashSet<String>();
        for (FolderSource file : files) {
            if (!paths.add(file.file().path())) throw new IllegalArgumentException("Duplicate folder file path");
        }
        sources = List.copyOf(Objects.requireNonNull(sources, "sources"));
        requireCapture(
                contractVersion,
                catalogDigest,
                itemKind,
                capturedAt,
                sources.stream().map(SourceCapture::kind).toList());
    }

    public JobFolderIndex withTexts(List<CitableText> selected) {
        return new JobFolderIndex(
                contractVersion, catalogDigest, itemKind, capturedAt, sources, refusals, files, selected);
    }

    /** What the capture established about each source, without its staged files. */
    public Retained retained() {
        return new Retained(
                contractVersion,
                catalogDigest,
                itemKind,
                capturedAt,
                sources.stream()
                        .map(source -> new RetainedSource(source.kind(), source.state()))
                        .toList());
    }

    /** The source states and time that history can still verify after the copy expires. */
    @JsonIgnoreProperties({"refusals", "files", "citableTexts"})
    public record Retained(
            SourceContractVersion contractVersion,
            String catalogDigest,
            String itemKind,
            Instant capturedAt,
            List<RetainedSource> sources) {
        public Retained {
            sources = List.copyOf(Objects.requireNonNull(sources, "sources"));
            requireCapture(
                    contractVersion,
                    catalogDigest,
                    itemKind,
                    capturedAt,
                    sources.stream().map(RetainedSource::kind).toList());
        }
    }

    /** One source's retained state and facts; see {@link Retained}. */
    @JsonIgnoreProperties({"files", "citation"})
    public record RetainedSource(SourceKind kind, SourceCaptureState state) {
        public RetainedSource {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(state, "state");
        }
    }

    private static void requireCapture(
            SourceContractVersion contractVersion,
            String catalogDigest,
            String itemKind,
            Instant capturedAt,
            List<SourceKind> sourceKinds) {
        Objects.requireNonNull(contractVersion, "contractVersion");
        Objects.requireNonNull(catalogDigest, "catalogDigest");
        if (!catalogDigest.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("Invalid catalog digest: " + catalogDigest);
        }
        Objects.requireNonNull(itemKind, "itemKind");
        Objects.requireNonNull(capturedAt, "capturedAt");
        if (sourceKinds.isEmpty()) {
            throw new IllegalArgumentException("sources must not be empty");
        }
        var kinds = new HashSet<SourceKind>();
        for (SourceKind kind : sourceKinds) {
            if (!kinds.add(Objects.requireNonNull(kind, "kind"))) {
                throw new IllegalArgumentException("Duplicate source capture: " + kind);
            }
        }
    }
}
