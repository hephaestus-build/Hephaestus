package de.tum.cit.aet.hephaestus.practices.practice;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.accounts.auditlog.AuditLog;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeTrialState;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeTrials;
import de.tum.cit.aet.hephaestus.practices.practice.dto.CreatePracticeRequestDTO;
import de.tum.cit.aet.hephaestus.practices.practice.dto.PracticeDraftDTO;
import de.tum.cit.aet.hephaestus.practices.practice.dto.PracticeProposalDTO;
import de.tum.cit.aet.hephaestus.practices.version.CatalogPracticeDocument;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeFiles;
import de.tum.cit.aet.hephaestus.practices.version.PracticeFolderInvalidException;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersion;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.version.SourceContractPins;
import de.tum.cit.aet.hephaestus.practices.version.dto.PracticeFileProblemDTO;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Saves practice folders to be tried, and lists and activates draft practices (ADR 0118 decision 7). A folder
 * whose slug the workspace lacks becomes a draft practice. A draft takes the folder as its next version. A practice in
 * use keeps its current version, and the folder becomes a version beside it to try.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class PracticeDraftService {
    private final PracticeDeletionTags tags;
    private final WorkspaceQueries workspaces;
    private final PracticeFiles files;
    private final PracticeVersionRepository versionRows;
    private final JsonMapper mapper;
    private final PracticeService practices;
    private final PracticeVersionService versions;
    private final SourceContractPins pins;
    private final PracticeDrafts drafts;
    private final PracticeGroupRepository groups;
    private final AuditLog audit;
    private final PracticeTrials trials;

    @Transactional
    public PracticeDraftDTO create(WorkspaceContext ctx, CreatePracticeRequestDTO input) {
        var practice = practices.createPractice(ctx, input, PracticeState.DRAFT);
        return view(practice, practice.getCurrentVersion(), List.of());
    }

    @Transactional
    public PracticeDraftDTO save(WorkspaceContext ctx, String slug, Map<String, String> folder) {
        var read = files.read(slug, folder);
        var document = read.document();
        if (document == null) throw new PracticeFolderInvalidException(read.problems());
        if (read.workflow() != null)
            throw new PracticeFolderInvalidException(List.of(PracticeFiles.workflowProblem(
                    "Remove the workflow package. A folder with a package can be checked, but not saved.")));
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
        // Decide whether this is still a draft under the same lock as activation.
        if (workspaces.findByIdForUpdate(ctx.id()).isEmpty())
            throw new EntityNotFoundException("Workspace", ctx.slug());
        var existing = drafts.find(ctx.id(), slug).orElse(null);
        if (existing == null) {
            var created = practices.createDraft(ctx, slug, document);
            return view(created, created.getCurrentVersion(), warnings);
        }
        if (!existing.getKind().equals(document.kind()))
            throw new InvalidInputException("A practice keeps the kind of work that it reviews.");
        if (existing.getState() == PracticeState.DRAFT) {
            var version = practices.updateDraft(ctx, existing, document);
            return view(existing, version, warnings);
        }
        var proposed = versions.propose(
                existing,
                document.definition(),
                SecurityUtils.getCurrentAccountId().orElse(null));
        practices.recordUnchanged(ctx, existing);
        return view(existing, proposed, warnings);
    }

    @Transactional(readOnly = true)
    public List<PracticeProposalDTO> proposals(WorkspaceContext ctx) {
        var proposals = versionRows.proposals(ctx.id());
        var histories = tags.histories(
                ctx.id(),
                proposals.stream()
                        .map(PracticeVersionRepository.Proposal::getPracticeId)
                        .collect(Collectors.toSet()),
                proposals.stream()
                        .filter(row -> PracticeState.DRAFT.name().equals(row.getState()))
                        .map(PracticeVersionRepository.Proposal::getPracticeId)
                        .collect(Collectors.toSet()));
        var tried = tried(
                ctx,
                proposals.stream()
                        .map(PracticeVersionRepository.Proposal::getVersionId)
                        .collect(Collectors.toSet()));
        return proposals.stream()
                // A draft that somebody deleted since the first read has no answer, and is no proposal any more.
                .flatMap(
                        row -> Optional.ofNullable(tried.get(row.getVersionId()))
                                .flatMap(answer -> proposal(row, answer, histories))
                                .stream())
                .toList();
    }

    private Map<Long, PracticeTrials.Tried> tried(WorkspaceContext ctx, Set<Long> versionIds) {
        return trials.tried(
                ctx.id(), versionIds, SecurityUtils.getCurrentAccountId().orElseThrow());
    }

    /**
     * A proposal of a practice in use has the pins that publishing it saves. Empty when publishing it would save the
     * current version again: nothing is left to decide.
     */
    private Optional<PracticeProposalDTO> proposal(
            PracticeVersionRepository.Proposal row, PracticeTrials.Tried tried, Map<Long, String> histories) {
        var state = PracticeState.valueOf(row.getState());
        var definition = mapper.readValue(row.getDefinition(), PracticeDefinition.class);
        if (state != PracticeState.DRAFT) {
            var current = mapper.readTree(row.getCurrentDefinition());
            definition = pins.forEdit(mapper.treeToValue(current, PracticeDefinition.class), definition);
            if (current.equals(mapper.valueToTree(definition))) return Optional.empty();
        }
        return Optional.of(new PracticeProposalDTO(
                EntityTagPrecondition.format(
                        tags.practice(row.getPracticeId(), row.getCurrentId(), state, row.getUpdatedAt(), histories)),
                row.getSlug(),
                row.getKind(),
                row.getGroupSlug(),
                state,
                definition,
                Long.toString(row.getVersionId()),
                row.getNumber(),
                Long.toString(row.getCurrentId()),
                tried.state(),
                tried.ownTrialId()));
    }

    /**
     * Takes a proposal out of {@link #proposals} for every admin. The version and its trials stay, and saving the same
     * definition again brings it back. Only a proposed version is a proposal of a practice in use, so this refuses the
     * current version, an earlier one and a draft.
     */
    @Transactional
    public void dismissProposal(WorkspaceContext ctx, long versionId) {
        if (workspaces.findByIdForUpdate(ctx.id()).isEmpty())
            throw new EntityNotFoundException("Workspace", ctx.slug());
        var version = versionRows
                .findByIdAndWorkspaceId(versionId, ctx.id())
                .orElseThrow(() -> new EntityNotFoundException("Proposal", String.valueOf(versionId)));
        if (!version.isProposed())
            throw new InvalidInputException("Only a proposal for a practice in use can be dismissed.");
        boolean dismissedBefore = versionRows.dismissProposal(ctx.id(), versionId) == 0;
        audit.record(ConfigAuditEntry.updated(
                ConfigAuditEntityType.PRACTICE_DEFINITION,
                version.getPractice().getId(),
                ctx.id(),
                new PracticeProposalSnapshot(version.getNumber(), dismissedBefore),
                new PracticeProposalSnapshot(version.getNumber(), true)));
    }

    /**
     * Puts a draft practice in use. It needs no trial: the app before the step and the MCP client in the answer say
     * when no trial gave an answer, by the rule of {@link #proposals}.
     *
     * @return whether the question of the version was tried, whoever tried it, and whether a trial gave an answer
     */
    @Transactional
    public PracticeTrialState activate(WorkspaceContext ctx, String slug, @Nullable String expectedVersionId) {
        var practice = practices.activate(ctx, slug, expectedVersionId);
        long version = Objects.requireNonNull(practice.getCurrentVersion().getId());
        return Objects.requireNonNull(tried(ctx, Set.of(version)).get(version)).state();
    }

    private PracticeDraftDTO view(Practice practice, PracticeVersion version, List<PracticeFileProblemDTO> warnings) {
        var group = practice.getGroup();
        return new PracticeDraftDTO(
                EntityTagPrecondition.format(tags.practice(version.getWorkspaceId(), practice)),
                practice.getSlug(),
                versions.definitionOf(version).name(),
                practice.getKind().value(),
                group == null ? null : group.getSlug(),
                practice.getState(),
                String.valueOf(version.getId()),
                version.getNumber(),
                Objects.equals(version.getId(), practice.getCurrentVersion().getId()),
                List.copyOf(warnings));
    }
}
