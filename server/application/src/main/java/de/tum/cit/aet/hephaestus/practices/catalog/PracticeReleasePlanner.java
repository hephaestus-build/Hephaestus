package de.tum.cit.aet.hephaestus.practices.catalog;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.practices.catalog.dto.PracticeReleaseFieldDTO;
import de.tum.cit.aet.hephaestus.practices.catalog.dto.PracticeReleasePreviewTargetDTO;
import de.tum.cit.aet.hephaestus.practices.catalog.dto.PracticeReleaseProposalDTO;
import de.tum.cit.aet.hephaestus.practices.catalog.dto.PracticeReleaseTargetDTO;
import de.tum.cit.aet.hephaestus.practices.catalog.dto.PreviewPracticeReleaseRequestDTO;
import de.tum.cit.aet.hephaestus.practices.contract.PinnedWorkflow;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeChangeRefusedException;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeChangeRefusedException.Reason;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeChanges;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeVersionStatuses;
import de.tum.cit.aet.hephaestus.practices.practice.dto.PracticeTargetDTO;
import de.tum.cit.aet.hephaestus.practices.version.CatalogPracticeDocument;
import de.tum.cit.aet.hephaestus.practices.version.FolderWorkflow;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinitionField;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinitionMerge;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReleaseChoice;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReviewDigest;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.version.Publication.TestState;
import de.tum.cit.aet.hephaestus.practices.version.SourceContractPins;
import de.tum.cit.aet.hephaestus.practices.version.StoredWorkflows;
import de.tum.cit.aet.hephaestus.practices.version.WorkflowComparison;
import de.tum.cit.aet.hephaestus.practices.version.dto.WorkflowPackageDTO;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Compares the practices of a workspace with the catalog and says what accepting an offer would change. It writes
 * nothing: {@link PracticeReleaseService} holds the transaction and the locks, and applies a plan.
 */
@Component
@RequiredArgsConstructor
@ConditionalOnServerRole
class PracticeReleasePlanner {
    private final CatalogService catalog;
    private final PracticeReviewDigest digest;
    private final PracticeRepository practices;
    private final PracticeVersionService versions;
    private final SourceContractPins pins;
    private final JsonMapper mapper;
    private final StoredWorkflows workflows;
    private final PracticeChanges changes;

    List<PracticeReleaseProposalDTO> list(long workspaceId, boolean includeDeclined) {
        var catalogNow = catalog.effectiveCatalog();
        var rows = practices.findAllForCatalog(workspaceId);
        var data = data(workspaceId, rows, catalogNow);
        var result = new ArrayList<PracticeReleaseProposalDTO>();
        for (var row : rows) {
            var source = row.getCatalogSlug();
            if (source == null) continue;
            var offer =
                    catalogNow.practice(source).filter(CatalogOffer::offered).orElse(null);
            if (offer == null || !row.getKind().equals(offer.effective().kind())) continue;
            if (!includeDeclined && pins.same(row.getCatalogBase(), offer.effective())) continue;
            if (sameAsOffer(row, offer.effective(), data)) continue;
            result.add(plan(row, data, null, null, false).proposal());
        }
        return result;
    }

    PracticeReleaseProposalDTO get(WorkspaceContext ctx, String slug, boolean includeDeclined) {
        var data = data(ctx);
        var row = data.practice(slug);
        if (!includeDeclined && pins.same(row.getCatalogBase(), data.offer(row).effective()))
            throw new EntityNotFoundException("Practice release", slug);
        return plan(row, data, null, null, false).proposal();
    }

    PracticeReleaseProposalDTO preview(WorkspaceContext ctx, String slug, PreviewPracticeReleaseRequestDTO request) {
        var data = data(ctx);
        return plan(data.practice(slug), data, request, null, false).proposal();
    }

    /** The reset tool obtains the expected version from the same read as the preview. */
    PracticeReleaseProposalDTO previewReset(WorkspaceContext ctx, String slug) {
        var data = data(ctx);
        var row = data.practice(slug);
        var request = new PreviewPracticeReleaseRequestDTO(
                Map.of(), PracticeReleaseChoice.OFFERED, List.of(target(row)), true);
        return plan(row, data, request, null, false).proposal();
    }

    record Data(
            List<Practice> rows, EffectiveCatalog catalog, WorkflowComparison files, Map<Long, PinnedWorkflow> pinned) {
        Practice practice(String slug) {
            return rows.stream()
                    .filter(row -> row.getSlug().equals(slug))
                    .findFirst()
                    .orElseThrow(() -> new EntityNotFoundException("Practice", slug));
        }

        CatalogOffer<CatalogPracticeDocument> offer(Practice practice) {
            var slug = practice.getCatalogSlug();
            if (slug == null) throw new EntityNotFoundException("Practice release", practice.getSlug());
            var offer = catalog.practice(slug).orElseThrow(() -> new EntityNotFoundException("Catalog practice", slug));
            if (!offer.offered())
                throw new EntityNotFoundException("This practice is no longer offered in the catalog.");
            return offer;
        }

        @Nullable
        WorkflowPackageDTO current(Practice row) {
            var pinnedVersion = pinned.get(row.getCurrentVersion().getId());
            return pinnedVersion == null ? null : WorkflowPackageDTO.of(pinnedVersion);
        }
    }

    Data data(WorkspaceContext ctx) {
        return data(ctx.id(), practices.findAllForCatalog(ctx.id()), catalog.effectiveCatalog());
    }

    private Data data(long workspaceId, List<Practice> rows, EffectiveCatalog effective) {
        var current = rows.stream().map(Practice::getCurrentVersion).toList();
        return new Data(
                rows,
                effective,
                workflows.comparison(workspaceId, current),
                workflows.pinned(
                        workspaceId,
                        current.stream()
                                .filter(v -> v.getWorkflow() != null)
                                .map(v -> Objects.requireNonNull(v.getId()))
                                .collect(Collectors.toSet())));
    }

    private boolean sameAsOffer(Practice row, CatalogPracticeDocument offer, Data data) {
        return pins.same(versions.definitionOf(row.getCurrentVersion()), offer.definition())
                && data.files().offered(row.getCurrentVersion().getWorkflow(), offer.workflow()) == null;
    }

    record Candidate(
            Practice practice,
            PracticeDefinition definition,
            boolean keepWorkflow,
            @Nullable FolderWorkflow folder,
            boolean exact,
            PracticeReleasePreviewTargetDTO view) {}

    record Plan(PracticeReleaseProposalDTO proposal, CatalogPracticeDocument document, List<Candidate> selected) {}

    Plan plan(
            Practice row,
            Data data,
            @Nullable PreviewPracticeReleaseRequestDTO request,
            @Nullable EntityTagPrecondition precondition,
            boolean writing) {
        var offer = data.offer(row);
        var document = offer.effective();
        if (!row.getKind().equals(document.kind()))
            throw new PracticeChangeRefusedException(
                    Reason.INCOMPATIBLE_WORKFLOW, row.getSlug(), "The catalog practice checks another kind of work.");
        var base = row.getCatalogBase();
        var current = versions.definitionOf(row.getCurrentVersion());
        var offered = pins.forCatalog(current, document.definition());
        var fields = pins.changes(base == null ? null : base.definition(), current, offered);
        var selected = request == null ? List.of(target(row)) : request.targets();
        var seen = selection(row, data, selected);
        boolean reset = request != null && request.reset();
        var workflow = request == null
                ? (data.files().offered(row.getCurrentVersion().getWorkflow(), base == null ? null : base.workflow())
                                == null
                        ? PracticeReleaseChoice.OFFERED
                        : PracticeReleaseChoice.CURRENT)
                : request.workflowChoice();
        var choices = request == null
                ? fields.stream()
                        .filter(PracticeDefinitionMerge.FieldChange::offeredChanged)
                        .collect(Collectors.toMap(
                                PracticeDefinitionMerge.FieldChange::field,
                                change -> PracticeReleaseFieldDTO.of(change).suggestion()))
                : request.choices();
        String tag = selectionTag(row, data, reset, choices, workflow, seen);
        if (writing) EntityTagPrecondition.requireExact(precondition, tag);
        if (reset && (seen.size() != 1 || !choices.isEmpty() || workflow != PracticeReleaseChoice.OFFERED))
            throw new InvalidInputException("A reset restores the whole offer for one practice.");
        var mixed = reset ? offered : PracticeDefinitionMerge.apply(fields, current, offered, choices);
        boolean keepWorkflow = workflow == PracticeReleaseChoice.CURRENT;
        // The proposed workflow replaces the script of a version that the upgrade could not convert.
        var merged = keepWorkflow ? mixed : mixed.withoutScript();
        var folder = document.workflow();
        var primary = candidate(row, merged, keepWorkflow, folder, data, true, document);
        var targets = new ArrayList<Candidate>();
        targets.add(primary);
        var original = data.current(row);
        if (!reset && original != null) {
            for (var other : data.rows()) {
                var shared = data.current(other);
                if (other.getSlug().equals(row.getSlug())
                        || shared == null
                        || !shared.key().equals(original.key())) continue;
                var next = keepWorkflow || folder == null || !folder.key().equals(shared.key())
                        ? null
                        : new FolderWorkflow(folder.key(), shared.practiceKey(), folder.files());
                var source = other.getCatalogSlug();
                var ownOffer = source == null
                        ? null
                        : data.catalog()
                                .practice(source)
                                .filter(CatalogOffer::offered)
                                .map(CatalogOffer::effective)
                                .orElse(null);
                if (next == null && seen.containsKey(other))
                    throw new PracticeChangeRefusedException(
                            Reason.INCOMPATIBLE_WORKFLOW,
                            other.getSlug(),
                            "This offer does not change the shared package.");
                targets.add(candidate(
                        other,
                        versions.definitionOf(other.getCurrentVersion()),
                        next == null,
                        next,
                        data,
                        seen.containsKey(other),
                        ownOffer));
            }
        }
        var chosen = targets.stream().filter(target -> target.view().selected()).toList();
        if (chosen.size() != seen.size())
            throw new InvalidInputException("Select only practices that share this workflow.");
        var view = primary.view();
        var displaced = fields.stream()
                .filter(PracticeDefinitionMerge.FieldChange::changedLocally)
                .map(PracticeDefinitionMerge.FieldChange::field)
                .filter(field -> !Objects.equals(
                        PracticeDefinitionMerge.value(field, current), PracticeDefinitionMerge.value(field, merged)))
                .toList();
        var projection = new PracticeReleaseProposalDTO(
                row.getSlug(),
                id(row),
                current,
                base == null ? null : base.definition(),
                offered,
                digest.of(offered),
                tag,
                fields.stream().map(PracticeReleaseFieldDTO::of).toList(),
                !pins.same(base, document),
                base == null
                        ? null
                        : PracticeVersionStatuses.workflow(row, base.definition(), workflows.describe(base.workflow())),
                view.before(),
                PracticeVersionStatuses.workflow(row, offered, workflows.describe(folder)),
                workflow,
                merged,
                displaced,
                !current.guidance().equals(merged.guidance()),
                view.needsExpectation(),
                chosen.stream().anyMatch(target -> target.view().mixed()),
                view.needsExpectation(),
                view.testState(),
                targets.stream().map(Candidate::view).toList(),
                keepWorkflow
                        ? null
                        : data.files().offered(row.getCurrentVersion().getWorkflow(), folder));
        return new Plan(projection, document, chosen);
    }

    private Candidate candidate(
            Practice practice,
            PracticeDefinition merged,
            boolean keep,
            @Nullable FolderWorkflow folder,
            Data data,
            boolean selected,
            @Nullable CatalogPracticeDocument offer) {
        var version = practice.getCurrentVersion();
        var before = versions.definitionOf(version);
        var pin = version.getWorkflow();
        var packaged = data.current(practice);
        var next = keep ? packaged : workflows.describe(folder);
        boolean samePackage = keep || data.files().offered(pin, folder) == null;
        boolean offeredPackage = offer != null
                && (keep
                        ? data.files().offered(pin, offer.workflow()) == null
                        : Objects.equals(offer.workflow(), folder));
        boolean changed = !samePackage || pins.comparable(merged).changesCriteriaOf(pins.comparable(before));
        boolean offeredCheck = offer != null
                && offeredPackage
                && !pins.comparable(merged).changesCriteriaOf(pins.comparable(offer.definition()));
        boolean exact = offer != null && offeredPackage && pins.same(offer.definition(), merged);
        String blocked = null;
        if (keep && folder == null && !selected) blocked = "This offer does not change the shared package.";
        try {
            if (keep && !before.equals(merged))
                workflows.requireFit(version.getWorkspaceId(), practice.getKind(), merged, pin);
            else if (!keep && folder != null) workflows.requireFit(practice.getKind(), merged, folder);
        } catch (InvalidInputException incompatible) {
            blocked = "This workflow cannot check the selected practice settings.";
        }
        if (merged.script() != null)
            blocked =
                    "The current version still has a script, and practice scripts are now workflows. Choose the proposed"
                            + " workflow, or save a workflow folder with this practice.";
        boolean mixed = changed && !offeredCheck;
        var view = new PracticeReleasePreviewTargetDTO(
                practice.getSlug(),
                before.name(),
                id(practice),
                PracticeVersionStatuses.workflow(practice, before, packaged),
                PracticeVersionStatuses.workflow(practice, merged, next),
                mixed ? TestState.NOT_TESTED : TestState.NOT_NEEDED,
                changed,
                mixed,
                selected,
                blocked);
        return new Candidate(practice, merged, keep, folder, exact, view);
    }

    private static String id(Practice row) {
        return Objects.requireNonNull(row.getCurrentVersion().getId()).toString();
    }

    private static PracticeReleaseTargetDTO target(Practice row) {
        return new PracticeReleaseTargetDTO(row.getSlug(), id(row), null, null);
    }

    Map<Practice, Long> selection(Practice open, Data data, List<PracticeReleaseTargetDTO> targets) {
        var seen = new LinkedHashMap<Practice, Long>();
        for (var target : targets) {
            if (!target.expectedVersionId().matches(PracticeTargetDTO.ID))
                throw new InvalidInputException("Name the current version of each selected practice.");
            if (seen.put(data.practice(target.practiceSlug()), Long.valueOf(target.expectedVersionId())) != null)
                throw new InvalidInputException("Name each practice only once.");
        }
        if (!seen.containsKey(open)) throw new InvalidInputException("Include the practice whose release you opened.");
        changes.requireCurrent(seen);
        return seen;
    }

    private String selectionTag(
            Practice open,
            Data data,
            boolean reset,
            Map<PracticeDefinitionField, PracticeReleaseChoice> choices,
            PracticeReleaseChoice workflow,
            Map<Practice, Long> seen) {
        var hash =
                new CanonicalDigest().add(open.getSlug()).addInt(reset ? 1 : 0).add(workflow.name());
        for (var field : PracticeDefinitionField.values()) {
            var choice = choices.get(field);
            hash.addNullable(choice == null ? null : choice.name());
        }
        seen.entrySet().stream()
                .sorted(Comparator.comparing(entry -> entry.getKey().getSlug()))
                .forEach(entry -> {
                    var row = entry.getKey();
                    var source = row.getCatalogSlug();
                    var offered = source == null
                            ? ""
                            : data.catalog()
                                    .practice(source)
                                    .filter(CatalogOffer::offered)
                                    .map(CatalogOffer::etag)
                                    .orElse("");
                    hash.add(row.getSlug()).add(tag(row, offered));
                });
        return hash.hex();
    }

    private String tag(Practice practice, String offeredTag) {
        return new CanonicalDigest()
                .add(practice.getId().toString())
                .add(Objects.requireNonNull(practice.getCurrentVersion().getId())
                        .toString())
                .addNullable(
                        practice.getCatalogBase() == null ? null : mapper.writeValueAsString(practice.getCatalogBase()))
                .add(offeredTag)
                // A reset also restores the catalog group, so a move after the preview makes the preview stale.
                .addNullable(
                        practice.getGroup() == null
                                ? null
                                : Objects.requireNonNull(practice.getGroup().getId())
                                        .toString())
                .addInt(practice.getPosition())
                .hex();
    }
}
