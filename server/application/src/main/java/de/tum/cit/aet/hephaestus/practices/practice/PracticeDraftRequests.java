package de.tum.cit.aet.hephaestus.practices.practice;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeChanges.Check;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeChanges.Draft;
import de.tum.cit.aet.hephaestus.practices.practice.dto.SavePracticeDraftRequestDTO;
import de.tum.cit.aet.hephaestus.practices.practice.dto.SharedWorkflowTargetDTO;
import de.tum.cit.aet.hephaestus.practices.version.CatalogPracticeDocument;
import de.tum.cit.aet.hephaestus.practices.version.FolderWorkflow;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeFiles;
import de.tum.cit.aet.hephaestus.practices.version.PracticeFolderInvalidException;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersion;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.version.StoredWorkflows;
import de.tum.cit.aet.hephaestus.practices.version.WorkflowPin;
import de.tum.cit.aet.hephaestus.practices.version.dto.PracticeFileProblemDTO;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Turns what an admin sends into drafts for {@link PracticeChanges#save}, which checks the versions again under its
 * lock. It reads in a transaction of its own: the save must not see a practice that was loaded before its lock.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class PracticeDraftRequests {
    private final PracticeFiles files;
    private final StoredWorkflows workflows;
    private final PracticeDrafts practices;
    private final PracticeGroupRepository groups;
    private final PracticeVersionRepository versionRows;
    private final PracticeVersionService versions;
    private final JsonMapper json;

    /** @param warnings what the save changes in the folder, such as a group that the workspace lacks */
    record Read(List<Draft> drafts, List<PracticeFileProblemDTO> warnings) {}

    @Transactional(readOnly = true)
    public Read folder(
            WorkspaceContext ctx,
            String slug,
            Map<String, String> folder,
            @Nullable Long expectedVersionId,
            List<SharedWorkflowTargetDTO> shared) {
        PracticeFiles.requireSize(folder);
        var read = files.read(slug, folder);
        var document = read.document();
        if (document == null) throw new PracticeFolderInvalidException(read.problems());
        var workflow = read.workflow();
        if (workflow != null) {
            try {
                workflows.requireFit(document.kind(), document.definition(), workflow);
            } catch (InvalidInputException invalid) {
                throw new PracticeFolderInvalidException(
                        List.of(PracticeFiles.workflowProblem(invalid.getMessage())), invalid);
            }
        } else if (!shared.isEmpty()) throw noPackageToShare();
        var warnings = new ArrayList<PracticeFileProblemDTO>();
        var groupSlug = document.groupSlug();
        if (groupSlug != null
                && groups.findByWorkspaceIdAndSlug(ctx.id(), groupSlug).isEmpty()) {
            warnings.add(new PracticeFileProblemDTO(
                    PracticeFiles.PRACTICE,
                    null,
                    null,
                    PracticeFileProblemDTO.UNKNOWN_GROUP,
                    "This workspace has no group " + groupSlug + ". The practice stays ungrouped."));
            document = new CatalogPracticeDocument(document.kind(), null, document.definition());
        }
        var own = new Draft(slug, expectedVersionId, document, workflow == null ? null : new Check.Packaged(workflow));
        var others = workflow == null
                ? Stream.<Draft>empty()
                : shared.stream()
                        .map(target -> other(
                                ctx,
                                target,
                                workflow.key(),
                                key -> new Check.Packaged(new FolderWorkflow(workflow.key(), key, workflow.files()))));
        return new Read(Stream.concat(Stream.of(own), others).toList(), warnings);
    }

    /** An edit of a version: only what the request names changes. */
    @Transactional(readOnly = true)
    public Read edit(WorkspaceContext ctx, String slug, SavePracticeDraftRequestDTO request) {
        var input = request.definition();
        var instructions = request.instructions();
        var choice = request.workflow();
        var shared = request.shared() == null ? List.<SharedWorkflowTargetDTO>of() : request.shared();
        if (input == null && instructions == null && choice == null)
            throw new InvalidInputException("Send the files, a definition, instructions or a workflow package.");
        if (instructions != null && choice != null)
            throw new InvalidInputException("Choose instructions or a workflow package, not both.");
        if (choice == null && !shared.isEmpty()) throw noPackageToShare();
        var practice = find(ctx, slug);
        var expected = request.expectedVersionId();
        if (expected == null)
            throw new PracticeChangeRefusedException(
                    PracticeChangeRefusedException.Reason.EXPECTED_VERSION_MISSING,
                    slug,
                    "This practice exists already. Name the version that this change is based on.");
        var base = base(ctx, practice, request.baseVersionId());
        var definition = input == null ? PracticeDefinition.readable(json, base.getDefinition()) : input.toDefinition();
        if (definition == null)
            throw new InvalidInputException(
                    "Hephaestus cannot read this version any more. Start the change from the current version.");
        // Instructions are for the standard workflow, which runs no script.
        if (instructions != null)
            definition = definition.withCriteria(instructions).withoutScript();
        var pin = instructions != null ? null : base.getWorkflow();
        if (choice != null) {
            definition = definition.withoutScript();
            pin = new WorkflowPin(Long.parseLong(choice.workflowVersionId()), choice.practiceKey());
        }
        var own = new Draft(
                slug,
                Long.parseLong(expected),
                new CatalogPracticeDocument(practice.getKind(), groupOf(practice), definition),
                pin == null ? null : new Check.Stored(pin));
        if (choice == null) return new Read(List.of(own), List.of());
        long workflowId = Long.parseLong(choice.workflowVersionId());
        // Empty for a package of another workspace, which the save then refuses as unknown.
        var key = workflows.keyOf(ctx.id(), workflowId);
        var others = shared.stream()
                .map(target -> other(
                        ctx, target, key, practiceKey -> new Check.Stored(new WorkflowPin(workflowId, practiceKey))));
        return new Read(Stream.concat(Stream.of(own), others).toList(), List.of());
    }

    /** The draft of another practice that uses this package: its own definition with the changed package. */
    private Draft other(
            WorkspaceContext ctx, SharedWorkflowTargetDTO target, @Nullable String key, Function<String, Check> check) {
        var practice = find(ctx, target.practiceSlug());
        var current = practice.getCurrentVersion();
        long currentId = Objects.requireNonNull(current.getId());
        var pinned = workflows.pinned(ctx.id(), Set.of(currentId)).get(currentId);
        if (pinned == null || !pinned.workflow().key().equals(key))
            throw new InvalidInputException(
                    "The practice " + practice.getSlug() + " does not use this workflow package.");
        return new Draft(
                practice.getSlug(),
                Long.parseLong(target.expectedVersionId()),
                new CatalogPracticeDocument(practice.getKind(), groupOf(practice), versions.definitionOf(current)),
                check.apply(pinned.practiceKey()));
    }

    private PracticeVersion base(WorkspaceContext ctx, Practice practice, @Nullable String versionId) {
        if (versionId == null) return practice.getCurrentVersion();
        return versionRows
                .findByIdAndWorkspaceId(Long.parseLong(versionId), ctx.id())
                .filter(version -> version.getPractice().getId().equals(practice.getId()))
                .orElseThrow(() -> new EntityNotFoundException("Practice version", versionId));
    }

    Practice find(WorkspaceContext ctx, String slug) {
        return practices.find(ctx.id(), slug).orElseThrow(() -> new EntityNotFoundException("Practice", slug));
    }

    private static @Nullable String groupOf(Practice practice) {
        var group = practice.getGroup();
        return group == null ? null : group.getSlug();
    }

    private static InvalidInputException noPackageToShare() {
        return new InvalidInputException("Only a workflow package can be shared with other practices.");
    }
}
