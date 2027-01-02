package de.tum.cit.aet.hephaestus.learning.version;

import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.evidence.WorkDeclarations;
import de.tum.cit.aet.hephaestus.learning.PracticeGuidanceRules;
import de.tum.cit.aet.hephaestus.learning.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.learning.contract.ReviewedByKind;
import de.tum.cit.aet.hephaestus.learning.spi.PracticeKind;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class PracticeDefinitionValidator {
    private static final Pattern CHECK_WORD =
            Pattern.compile("\\b(?:MET|NOT_MET|DOES_NOT_APPLY|COULD_NOT_DETERMINE)\\b");
    /** A stored version from before workflows may still hold a script. No new version gets one. */
    static final String SCRIPT_REFUSED =
            "Practice scripts are now workflows. Save a workflow.ts with this practice. The guide \"Practice files\""
                    + " has two examples.";

    private final WorkDeclarations work;
    private final ItemDescriptorRegistry items;
    private final IntegrationManifestRegistry manifests;

    public void validate(PracticeKind kind, PracticeDefinition definition) {
        if (definition.script() != null) throw new InvalidInputException(SCRIPT_REFUSED);
        var descriptors = items.reviewable(kind.value());
        if (descriptors.isEmpty()) throw new InvalidInputException("Choose a kind of work that Hephaestus can review.");
        if (validateSubmission(descriptors, definition)) return;
        var live = descriptors.stream().filter(d -> !d.kind().isCapturedWork()).toList();
        if (live.isEmpty())
            throw new InvalidInputException("Choose parts and events available for the submitted work.");
        validateEvents(live, definition);
        for (var descriptor : live) validate(descriptor, definition);
    }

    private boolean validateSubmission(List<ItemDescriptor> descriptors, PracticeDefinition definition) {
        if (definition.about() != null || !definition.reviewOn().events().isEmpty()) return false;
        for (var descriptor : descriptors) {
            if (!descriptor.kind().isCapturedWork()
                    || UncapturableReads.of(
                                    items, definition.reads(), descriptor.kind().value())
                            != null) continue;
            validate(descriptor, definition);
            return true;
        }
        return false;
    }

    /** A workspace can ask only for parts and destinations offered by its connected readers. */
    public void validate(long workspaceId, PracticeKind kind, PracticeDefinition definition) {
        if (definition.script() != null) throw new InvalidInputException(SCRIPT_REFUSED);
        var descriptors = items.reviewable(kind.value());
        if (validateSubmission(descriptors, definition)) return;
        var connected = work.connected(workspaceId).stream()
                .filter(d -> items.common(d.kind()).equals(kind.value()))
                .toList();
        if (connected.isEmpty()) throw new InvalidInputException("Choose a kind of work from a connected integration.");
        var requested = definition.reads().sources().stream()
                .map(PracticeReadSource::source)
                .collect(Collectors.toSet());
        validateEvents(connected.stream().map(d -> items.require(d.kind())).toList(), definition);
        for (var declaration : connected) {
            if (!declaration.sources().containsAll(requested))
                throw new InvalidInputException("Choose parts that the connected integrations can read.");
            for (var read : definition.reads().sources()) {
                if (read.need() == ReadNeed.COMPLETE && !declaration.complete().contains(read.source()))
                    throw new InvalidInputException("This integration cannot read the whole source.");
            }
            validate(items.require(declaration.kind()), definition);
        }
        if (definition.about() != null
                && connected.stream()
                        .noneMatch(declaration -> declaration.destinations().contains(CopyCapability.PRACTICE_PAGE)
                                || (definition.about() == AboutRole.AUTHOR && work.commentsOn(declaration.kind()))))
            throw new InvalidInputException(
                    "Choose a kind of work that can receive feedback on the work or on the private practice page.");
    }

    /** One tool that sends an event is enough. In another tool of the same kind the event starts nothing. */
    private void validateEvents(List<ItemDescriptor> descriptors, PracticeDefinition definition) {
        var events = definition.reviewOn().events();
        if (events.size() > 100) throw new InvalidInputException("Choose at most 100 review events.");
        var offered = descriptors.stream()
                .flatMap(descriptor -> manifests.kind(descriptor.kind()).stream())
                .flatMap(item -> item.events().keySet().stream())
                .filter(ReviewOn::offers)
                .map(EventType::wire)
                .collect(Collectors.toSet());
        if (!offered.containsAll(events))
            throw new InvalidInputException("Choose review events offered for this item kind.");
    }

    private void validate(ItemDescriptor descriptor, PracticeDefinition definition) {
        var capabilities = descriptor.reviewCapabilities();
        text(definition.name(), 3, 128, "practice name");
        text(definition.criteria(), 1, 50_000, "criteria");
        var unoffered =
                UnofferedItemCapabilities.of(manifests.kind(descriptor.kind()).orElseThrow(), definition);
        if (unoffered != null && unoffered.about() != null) {
            throw new InvalidInputException("Choose an About role offered for this item kind.");
        }
        definition.reviewOn().state().forEach((dimension, values) -> {
            var declared = capabilities.reviewOnStateDimensions().stream()
                    .filter(option -> option.key().equals(dimension))
                    .findFirst()
                    .orElseThrow(() -> new InvalidInputException("Choose a known review state dimension."));
            if (values.isEmpty()
                    || values.size() > 100
                    || values.stream()
                            .anyMatch(value -> value.isBlank()
                                    || value.length() > 200
                                    || declared.values().stream()
                                            .noneMatch(option -> option.value().equals(value)))) {
                throw new InvalidInputException("Choose values offered for this review state dimension.");
            }
        });
        boolean automated = definition.reviewedBy().by() == ReviewedByKind.HEPHAESTUS;
        validateReads(descriptor.kind(), definition.reads(), automated);
        if (definition.appliesWhen() != null) {
            for (var clause : definition.appliesWhen().anyOf()) {
                String aspect = clause.changedPath() != null
                        ? "CHANGED_PATH"
                        : clause.diffContains() != null
                                ? "DIFF_CONTAINS"
                                : clause.hasItems() != null ? "HAS_ITEMS" : "MERGED";
                if (!capabilities.appliesWhenSupportedAspects().contains(aspect)) {
                    throw new InvalidInputException("This item kind cannot check the selected condition.");
                }
                if (clause.hasItems() != null
                        && !capabilities.appliesWhenEvidenceCollections().contains(clause.hasItems())) {
                    throw new InvalidInputException("Choose an evidence collection offered for this item kind.");
                }
            }
        }
        var guidance = definition.guidance();
        guidance(guidance.whyItMatters());
        guidance(guidance.whatGoodLooksLike());
        guidance(guidance.goingWell());
        if (guidance.visual() != null) {
            PracticeGuidanceRules.validateVisual(
                    guidance.visual().svg(), guidance.visual().alt());
            guidance(guidance.visual().alt());
        }
        if (guidance.guide() != null) {
            PracticeGuidanceRules.validateGuide(
                    guidance.guide().markdown(), guidance.guide().figures());
            guidance(guidance.guide().markdown());
        }
    }

    private void validateReads(ItemKind kind, PracticeReads reads, boolean automated) {
        var applicable = items.sourcesFor(kind.value());
        for (var source : reads.sources()) {
            if (!applicable.contains(source.source())) {
                throw new InvalidInputException("Choose read sources offered for this item kind.");
            }
        }
        if (automated && reads.sources().stream().noneMatch(source -> source.need() != ReadNeed.OPTIONAL)) {
            throw new InvalidInputException("Hephaestus needs at least one required read source.");
        }
    }

    private static void text(String value, int min, int max, String field) {
        if (value.isBlank() || value.length() < min || value.length() > max) {
            throw new InvalidInputException("Use " + min + " to " + max + " characters for the " + field + ".");
        }
    }

    private static void guidance(@Nullable String value) {
        if (value != null && CHECK_WORD.matcher(value).find()) {
            throw new InvalidInputException("Use plain guidance without review outcome labels.");
        }
    }
}
