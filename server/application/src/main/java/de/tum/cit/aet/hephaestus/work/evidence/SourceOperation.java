package de.tum.cit.aet.hephaestus.work.evidence;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.logging.StructuredLogKeys;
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
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** One read of a pinned item. Derive the handler and the permitted output together, without a second registry. */
record SourceOperation(
        IntegrationKind tool,
        ItemKind target,
        SourceUsePurpose purpose,
        SourceContractVersion version,
        ItemEvidence evidence,
        Map<SourceKind, SourceContract> outputs,
        SourceOperationManifest.Reader reader) {
    private static final Logger log = LoggerFactory.getLogger(SourceOperation.class);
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
    Optional<List<Section>> admit(long workspace, List<Section> sections) {
        if (sections.size() > SCOPES.size()) return refuse(workspace, "TOO_MANY_SECTIONS", null, null);
        var scopes = new HashSet<String>();
        var occurrences = new HashSet<String>();
        var admitted = new ArrayList<Section>();
        int remaining = MAX_TEXT_BYTES;
        for (var section : sections) {
            var scope = section.scope();
            if (!SCOPES.contains(scope) || !scopes.add(scope)) {
                return refuse(workspace, "SCOPE_UNKNOWN_OR_REPEATED", scope, null);
            }
            switch (section.status()) {
                case "stale", "unavailable", "withheld", "unsupported" -> {
                    var status = section.status().equals("stale") ? "unavailable" : section.status();
                    // The name of what is missing is the adapter's own words. A refusal and a stale copy give none.
                    boolean named = Set.of("unavailable", "unsupported").contains(section.status());
                    admitted.add(new Section(scope, status, List.of(), named ? section.omissions() : List.of()));
                    continue;
                }
                case "complete" -> {
                    if (!section.omissions().isEmpty()) {
                        return refuse(workspace, "COMPLETE_WITH_OMISSIONS", scope, null);
                    }
                    if (scope.equals("record")
                            && section.entries().isEmpty()
                            && !Objects.requireNonNull(outputs.get(evidence.recordSource()))
                                    .completenessPolicy()
                                    .supportsEmpty()) {
                        return refuse(workspace, "RECORD_EMPTY", scope, evidence.recordSource());
                    }
                }
                case "partial" -> {
                    if (section.omissions().isEmpty()
                            || section.omissions().stream().anyMatch(String::isBlank)) {
                        return refuse(workspace, "PARTIAL_WITHOUT_OMISSION", scope, null);
                    }
                }
                default -> {
                    return refuse(workspace, "STATUS_UNKNOWN", scope, null);
                }
            }
            var tree = section.tree();
            if (tree != null
                    && (!scope.equals("repository")
                            || !outputs.containsKey(tree.kind())
                            || tree.revision().isBlank())) {
                return refuse(workspace, "TREE_NOT_ALLOWED", scope, tree.kind());
            }
            if (section.entries().size() > MAX_ENTRIES - occurrences.size()) {
                return refuse(workspace, "TOO_MANY_ENTRIES", scope, null);
            }
            for (var entry : section.entries()) {
                if (!occurrences.add(entry.source())) {
                    return refuse(workspace, "ENTRY_REPEATED", scope, entry.kind());
                }
                var broken = brokenRule(section, entry);
                if (broken != null) return refuse(workspace, broken, scope, entry.kind());
                if (entry.text().length() > remaining) return refuse(workspace, "TOO_LARGE", scope, entry.kind());
                remaining -= entry.text().getBytes(StandardCharsets.UTF_8).length;
                if (remaining < 0) return refuse(workspace, "TOO_LARGE", scope, entry.kind());
            }
            admitted.add(section);
        }
        return occurrences.isEmpty()
                ? refuse(workspace, "NOTHING_READ", null, null)
                : Optional.of(List.copyOf(admitted));
    }

    /** One refused section ends the whole copy, so the record names the source and the rule, and no content. */
    private Optional<List<Section>> refuse(
            long workspace, String rule, @Nullable String scope, @Nullable SourceKind source) {
        var event = log.atWarn()
                .addKeyValue("event.name", "source.copy.refused")
                .addKeyValue(StructuredLogKeys.WORKSPACE_ID, workspace)
                .addKeyValue("integration.kind", tool.name())
                .addKeyValue("source.rule", rule);
        if (scope != null) event = event.addKeyValue("source.section", scope);
        if (source != null) event = event.addKeyValue("source.kind", source.value());
        event.log("A copy of a piece of work broke a rule of its source");
        return Optional.empty();
    }

    private static boolean validPath(String path) {
        if (path.length() > 1024 || path.contains("\\") || path.chars().anyMatch(Character::isISOControl)) return false;
        for (var part : path.split("/", -1)) {
            if (part.isBlank() || part.equals("..") || part.equals(".")) return false;
        }
        return true;
    }

    private @Nullable String brokenRule(Section section, Entry entry) {
        var contract = outputs.get(entry.kind());
        if (contract == null) return "SOURCE_NOT_ALLOWED";
        if (entry.source().length() > 1024
                || entry.source().isBlank()
                || entry.revision().length() > 1024
                || entry.revision().isBlank()
                || !validPath(entry.path())) return "ADDRESS_NOT_VALID";
        if (section.scope().equals("record") && !entry.kind().equals(evidence.recordSource())) {
            return "NOT_THE_RECORD_SOURCE";
        }
        if (section.status().equals("complete")
                && !contract.completenessPolicy().supportsComplete()) {
            return "COMPLETE_NOT_SUPPORTED";
        }
        var base = entry.base();
        if (section.scope().equals("change") && (base == null || base.isBlank())) return "BASE_MISSING";
        boolean side = switch (contract.citation().side()) {
            case REQUIRED -> entry.side() != null;
            case FORBIDDEN -> entry.side() == null;
            case OPTIONAL -> true;
        };
        return side ? null : "SIDE_NOT_ALLOWED";
    }
}
