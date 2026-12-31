package de.tum.cit.aet.hephaestus.work.evidence;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations.Entry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations.Section;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.ItemEvidence;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.SourceOperationManifest;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/** One read of a pinned item. Derive the handler and the permitted output together, without a second registry. */
record SourceOperation(
        IntegrationKind tool,
        ItemKind target,
        SourceUsePurpose purpose,
        SourceContractVersion version,
        ItemEvidence evidence,
        Map<SourceKind, SourceContract> outputs,
        SourceOperationManifest.Reader reader) {
    private static final Set<String> SCOPES = Set.of(
            "record",
            "discussion",
            "decisions",
            "issues",
            "commits",
            "change",
            "repository",
            "tests",
            "document",
            "answer");
    private static final int MAX_ENTRIES = 50_000;
    private static final int MAX_TEXT_BYTES = 64 * 1024 * 1024;

    String key() {
        return tool.path() + "." + target.value() + ".read";
    }

    static Optional<SourceOperation> declare(
            IntegrationManifest manifest,
            ItemDescriptor descriptor,
            boolean submitted,
            SourceUsePurpose purpose,
            SourceCatalog catalog) {
        if (!(manifest instanceof SourceOperationManifest reads)
                || !descriptor.reviewable()
                || submitted != (manifest.kind().family() == IntegrationFamily.SUBMISSION)) return Optional.empty();
        var kinds = submitted
                ? manifest.submittedKinds()
                : manifest.reviewContribution().observes();
        var kind = descriptor.kind();
        if (!kinds.contains(kind)) return Optional.empty();
        var outputs = catalog.sources().stream()
                .filter(contract -> contract.appliesTo(kind.value())
                        && contract.permittedUses().contains(purpose))
                .collect(Collectors.toUnmodifiableMap(SourceContract::kind, Function.identity()));
        var evidence = descriptor.evidence();
        if (!outputs.containsKey(evidence.recordSource())) return Optional.empty();
        return reads.reader(kind)
                .map(reader -> new SourceOperation(
                        manifest.kind(), kind, purpose, catalog.version(), evidence, outputs, reader));
    }

    /** Refusals carry no data. An omitted or withdrawn section cannot prove that the source was empty. */
    Optional<List<Section>> admit(List<Section> sections) {
        if (sections.size() > SCOPES.size()) return Optional.empty();
        var scopes = new HashSet<String>();
        var occurrences = new HashSet<String>();
        var admitted = new ArrayList<Section>();
        int remaining = MAX_TEXT_BYTES;
        for (var section : sections) {
            var scope = section.scope();
            if (!SCOPES.contains(scope) || !scopes.add(scope)) return Optional.empty();
            switch (section.status()) {
                case "stale", "unavailable", "withheld", "unsupported" -> {
                    var status = section.status().equals("stale") ? "unavailable" : section.status();
                    // The name of what is missing is the adapter's own words. A refusal and a stale copy give none.
                    boolean named = Set.of("unavailable", "unsupported").contains(section.status());
                    admitted.add(new Section(scope, status, List.of(), named ? section.omissions() : List.of()));
                    continue;
                }
                case "complete" -> {
                    if (!section.omissions().isEmpty()
                            || (scope.equals("record")
                                    && section.entries().isEmpty()
                                    && !Objects.requireNonNull(outputs.get(evidence.recordSource()))
                                            .completenessPolicy()
                                            .supportsEmpty())) return Optional.empty();
                }
                case "partial" -> {
                    if (section.omissions().isEmpty()
                            || section.omissions().stream().anyMatch(String::isBlank)) return Optional.empty();
                }
                default -> {
                    return Optional.empty();
                }
            }
            var tree = section.tree();
            if (tree != null
                    && (!scope.equals("repository")
                            || !outputs.containsKey(tree.kind())
                            || tree.revision().isBlank())) return Optional.empty();
            if (section.entries().size() > MAX_ENTRIES - occurrences.size()) return Optional.empty();
            for (var entry : section.entries()) {
                if (!occurrences.add(entry.source())
                        || !allows(section, entry)
                        || entry.text().length() > remaining) return Optional.empty();
                remaining -= entry.text().getBytes(StandardCharsets.UTF_8).length;
                if (remaining < 0) return Optional.empty();
            }
            admitted.add(section);
        }
        return occurrences.isEmpty() ? Optional.empty() : Optional.of(List.copyOf(admitted));
    }

    private static boolean validPath(String path) {
        if (path.length() > 1024 || path.contains("\\") || path.chars().anyMatch(Character::isISOControl)) return false;
        for (var part : path.split("/", -1)) {
            if (part.isBlank() || part.equals("..") || part.equals(".")) return false;
        }
        return true;
    }

    private boolean allows(Section section, Entry entry) {
        var contract = outputs.get(entry.kind());
        if (contract == null
                || entry.source().length() > 1024
                || entry.source().isBlank()
                || entry.revision().length() > 1024
                || entry.revision().isBlank()
                || !validPath(entry.path())
                || (section.scope().equals("record") && !entry.kind().equals(evidence.recordSource()))
                || (section.status().equals("complete")
                        && !contract.completenessPolicy().supportsComplete())) return false;
        var base = entry.base();
        if (section.scope().equals("change") && (base == null || base.isBlank())) return false;
        return switch (contract.citation().side()) {
            case REQUIRED -> entry.side() != null;
            case FORBIDDEN -> entry.side() == null;
            case OPTIONAL -> true;
        };
    }
}
