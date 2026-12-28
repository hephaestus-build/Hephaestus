package de.tum.cit.aet.hephaestus.practices.practice;

import de.tum.cit.aet.hephaestus.practices.contract.ReviewablePractices;
import de.tum.cit.aet.hephaestus.practices.contract.ReviewedByKind;
import de.tum.cit.aet.hephaestus.practices.contract.VersionContent;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReadSource;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReads;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionRepository.ContentRow;
import de.tum.cit.aet.hephaestus.practices.version.ReviewLimit;
import de.tum.cit.aet.hephaestus.practices.version.UncapturableReads;
import de.tum.cit.aet.hephaestus.practices.version.UnofferedItemCapabilities;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventName;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
@RequiredArgsConstructor
class ReviewablePracticesAdapter implements ReviewablePractices {
    private final PracticeVersionRepository versions;
    private final JsonMapper json;
    private final ItemDescriptorRegistry items;
    private final ClasspathSourceCatalogRegistry catalogs;

    @Override
    public Map<Long, VersionContent> contents(long workspaceId, Set<Long> versionIds) {
        if (versionIds.isEmpty()) return Map.of();
        var result = new HashMap<Long, VersionContent>();
        for (var row : versions.findContents(workspaceId, versionIds)) {
            var definition = PracticeDefinition.readable(json, row.definition());
            if (definition != null) result.put(row.versionId(), content(row, definition));
        }
        return Map.copyOf(result);
    }

    private VersionContent content(ContentRow row, PracticeDefinition definition) {
        var condition = definition.appliesWhen();
        var scan = definition.scan();
        var about = definition.about();
        var descriptor = items.descriptorFor(row.itemKind()).orElse(null);
        var unoffered = descriptor == null
                ? new UnofferedItemCapabilities(definition.reviewOn().events(), about)
                : UnofferedItemCapabilities.of(descriptor, definition);
        var events = unoffered == null ? List.<ItemEventName>of() : unoffered.events();
        var unsupportedAbout = unoffered == null ? null : unoffered.about();
        return new VersionContent(
                row.practiceId(),
                row.versionId(),
                row.number(),
                row.slug(),
                definition.name(),
                definition.criteria(),
                definition.reviewedBy().limits().stream()
                        .map(ReviewLimit::description)
                        .toList(),
                about == null ? null : about.name(),
                reads(definition.reads()),
                condition == null
                        ? null
                        : new VersionContent.Condition(
                                condition.anyOf().stream()
                                        .map(clause -> new VersionContent.Clause(
                                                clause.changedPath(),
                                                clause.diffContains(),
                                                clause.hasItems(),
                                                Boolean.TRUE.equals(clause.merged())))
                                        .toList(),
                                condition.otherwise()),
                scan == null
                        ? null
                        : new VersionContent.Scan(
                                scan.itemKind().value(),
                                scan.include(),
                                scan.exclude(),
                                scan.context(),
                                reads(scan.reads())),
                row.reviewDigest(),
                row.meaningKey(),
                new VersionContent.Unsupported(
                        definition.reviewedBy().by() != ReviewedByKind.HEPHAESTUS,
                        events.stream().map(ItemEventName::value).toList(),
                        unsupportedAbout == null ? null : unsupportedAbout.name(),
                        unsupportedReads(definition.reads(), row.itemKind().value()),
                        scan == null
                                ? null
                                : unsupportedReads(scan.reads(), scan.itemKind().value())));
    }

    private static VersionContent.Reads reads(PracticeReads reads) {
        return new VersionContent.Reads(
                reads.contract(),
                reads.sources().stream().map(ReviewablePracticesAdapter::read).toList());
    }

    private VersionContent.@Nullable UnsupportedReads unsupportedReads(PracticeReads reads, String itemKind) {
        var unsupported = UncapturableReads.of(catalogs, reads, itemKind);
        return unsupported == null
                ? null
                : new VersionContent.UnsupportedReads(
                        unsupported.currentContract(),
                        unsupported.sources().stream()
                                .map(ReviewablePracticesAdapter::read)
                                .toList());
    }

    private static VersionContent.Read read(PracticeReadSource source) {
        return new VersionContent.Read(source.source().value(), source.need());
    }
}
