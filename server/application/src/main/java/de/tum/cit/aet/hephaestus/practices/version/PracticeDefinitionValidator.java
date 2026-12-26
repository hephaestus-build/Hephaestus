package de.tum.cit.aet.hephaestus.practices.version;

import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.practices.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.practices.contract.ReviewedByKind;
import de.tum.cit.aet.hephaestus.practices.definition.DefinitionSize;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.util.HashSet;
import java.util.List;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
@RequiredArgsConstructor
public class PracticeDefinitionValidator {
    private static final Pattern RESULT_WORD =
            Pattern.compile("\\b(?:MET|NOT_MET|DOES_NOT_APPLY|COULD_NOT_DETERMINE)\\b");
    private final JsonMapper mapper;
    private final ClasspathSourceCatalogRegistry sources;
    private final ItemDescriptorRegistry items;

    /** Validates a definition that a person authored: it must pin the current source contract. */
    public void validate(ItemKind kind, PracticeDefinition definition) {
        validate(kind, definition, false);
    }

    /**
     * Validates a definition that the catalog holds, or that a new version keeps from the version before it. It may
     * keep an earlier pin while every source it reads is identical in the current contract
     * (item-source-contract.mdx, Compatible earlier versions).
     */
    public void validateBundled(ItemKind kind, PracticeDefinition definition) {
        validate(kind, definition, true);
    }

    private void validate(ItemKind kind, PracticeDefinition definition, boolean bundled) {
        DefinitionSize.check(mapper, definition);
        var descriptor = items.require(kind);
        var capabilities = descriptor.reviewCapabilities();
        text(definition.name(), 3, 128, "practice name");
        text(definition.criteria(), 1, 50_000, "criteria");
        if (definition.script() != null)
            text(definition.script(), 1, PracticeDefinition.MAX_PRACTICE_SCRIPT_LENGTH, "practice script");
        if (definition.reviewOn().events().size() > 100) {
            throw new InvalidInputException("Choose at most 100 review events.");
        }
        var unoffered = UnofferedItemCapabilities.of(descriptor, definition);
        if ((unoffered != null && !unoffered.events().isEmpty())
                || descriptor.events().stream()
                        .anyMatch(option -> !option.bindableForAuthoring()
                                && definition.reviewOn().events().contains(option.name()))) {
            throw new InvalidInputException("Choose review events offered for this item kind.");
        }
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
        // Every reviewer keeps the reads, script and scan, so a reviewer change can be undone; only Hephaestus uses
        // them.
        boolean automated = definition.reviewedBy().by() == ReviewedByKind.HEPHAESTUS;
        validateReads(kind, definition.reads(), automated, bundled);
        var scan = definition.scan();
        if (scan != null) {
            if (!capabilities.scanItemKinds().contains(scan.itemKind())) {
                throw new InvalidInputException("This item kind does not support the selected scan item kind.");
            }
            validateReads(scan.itemKind(), scan.reads(), automated, bundled);
        }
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
        questions(
                definition.questions(),
                scan != null,
                definition.script() != null,
                definition.reads().sources().stream()
                        .anyMatch(source -> capabilities.toolReadSources().contains(source.source())));
        var guidance = definition.guidance();
        guidance(guidance.whyItMatters());
        guidance(guidance.whatGoodLooksLike());
        guidance(guidance.goingWell());
        if (guidance.visual() != null) {
            PracticeGuidanceRules.validate(guidance.visual());
            guidance(guidance.visual().alt());
        }
        if (guidance.guide() != null) {
            PracticeGuidanceRules.validate(guidance.guide());
            guidance(guidance.guide().markdown());
        }
    }

    private void validateReads(ItemKind kind, PracticeReads reads, boolean automated, boolean bundled) {
        boolean current = reads.contract().equals(sources.current().version().value());
        boolean keptEarlierPin = bundled
                && sources.acceptsPin(
                        reads.contract(),
                        reads.sources().stream().map(PracticeReadSource::source).toList());
        if (!current && !keptEarlierPin) {
            throw new InvalidInputException("Choose the current source contract for a new definition.");
        }
        var applicable = sources.current().sourcesFor(kind.value());
        for (var source : reads.sources()) {
            if (!applicable.contains(source.source())) {
                throw new InvalidInputException("Choose read sources offered for this item kind.");
            }
            if (source.need() == ReadNeed.COMPLETE
                    && !sources.requireSource(source.source())
                            .completenessPolicy()
                            .supportsComplete()) {
                throw new InvalidInputException("This source cannot provide a complete capture.");
            }
        }
        if (automated && reads.sources().stream().noneMatch(source -> source.need() != ReadNeed.OPTIONAL)) {
            throw new InvalidInputException("Hephaestus needs at least one required read source.");
        }
    }

    /**
     * Each question is asked on its own and decides in its order, so a key names one question and a text is one line.
     * A scan reviews its files in a session of their own, which asks no questions. The questions replace the review that
     * a practice's own script would ask for, so a practice has a script or questions, not both. Each answer cites lines
     * of the brief, and a source that a session reads only with tools is in no brief.
     */
    private static void questions(
            @Nullable List<PracticeQuestion> questions, boolean scans, boolean scripted, boolean readsWithTools) {
        if (questions == null) return;
        if (scans) throw new InvalidInputException("A practice that scans files cannot have questions.");
        if (readsWithTools) {
            throw new InvalidInputException(
                    "A practice that reads the repository files cannot have questions. Remove the questions or the repository files.");
        }
        if (scripted) {
            throw new InvalidInputException(
                    "A practice that has its own script cannot have questions. Remove the script or the questions.");
        }
        if (questions.size() > PracticeQuestion.MAX_COUNT) {
            throw new InvalidInputException("Ask at most " + PracticeQuestion.MAX_COUNT + " questions.");
        }
        var keys = new HashSet<String>();
        for (var question : questions) {
            if (!question.key().matches(PracticeQuestion.KEY_PATTERN)) {
                throw new InvalidInputException(
                        "Give each question a key of lowercase letters, digits and hyphens, at most 64 characters.");
            }
            if (!keys.add(question.key())) throw new InvalidInputException("Give each question its own key.");
            text(question.text(), 1, PracticeQuestion.TEXT_MAX_LENGTH, "question");
            if (question.text().indexOf('\n') >= 0 || question.text().indexOf('\r') >= 0) {
                throw new InvalidInputException("Write each question on one line.");
            }
        }
    }

    private static void text(String value, int min, int max, String field) {
        if (value.isBlank() || value.length() < min || value.length() > max) {
            throw new InvalidInputException("Use " + min + " to " + max + " characters for the " + field + ".");
        }
    }

    private static void guidance(@Nullable String value) {
        if (value != null && RESULT_WORD.matcher(value).find()) {
            throw new InvalidInputException("Use plain guidance without review outcome labels.");
        }
    }
}
