package de.tum.cit.aet.hephaestus.practices;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditPort;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.catalog.CatalogPracticeDocument;
import de.tum.cit.aet.hephaestus.practices.dto.CreatePracticeRequestDTO;
import de.tum.cit.aet.hephaestus.practices.dto.PracticeDraftDTO;
import de.tum.cit.aet.hephaestus.practices.dto.PracticeFileProblemDTO;
import de.tum.cit.aet.hephaestus.practices.dto.PracticeProposalDTO;
import de.tum.cit.aet.hephaestus.practices.model.Practice;
import de.tum.cit.aet.hephaestus.practices.model.PracticeState;
import de.tum.cit.aet.hephaestus.practices.model.PracticeVersion;
import de.tum.cit.aet.hephaestus.practices.spi.PracticeTrials;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Saves practice folders to be tried, and lists, activates and deletes draft practices (ADR 0118 decision 7). A folder
 * whose slug the workspace lacks becomes a draft practice. A draft takes the folder as its next version. A practice in
 * use keeps its current version, and the folder becomes a version beside it to try.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class PracticeDraftService {
    private final WorkspaceQueries workspaces;
    private final PracticeFiles files;
    private final PracticeVersionRepository versionRows;
    private final JsonMapper mapper;
    private final PracticeService practices;
    private final PracticeVersionService versions;
    private final PracticeDrafts drafts;
    private final PracticeRepository rows;
    private final PracticeGroupRepository groups;
    private final ConfigAuditPort audit;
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
            var draft = document;
            var version = drafts.withDrafts(() -> practices.updateDraft(ctx, existing, draft));
            return view(existing, version, warnings);
        }
        var tried = versions.tryOut(
                existing,
                document.definition(),
                SecurityUtils.getCurrentAccountId().orElse(null));
        practices.recordUnchanged(ctx, existing);
        return view(existing, tried, warnings);
    }

    @Transactional(readOnly = true)
    public List<PracticeDraftDTO> list(WorkspaceContext ctx) {
        return drafts
                .withDrafts(() -> rows.findByWorkspaceIdAndStateOrderBySlugAsc(ctx.id(), PracticeState.DRAFT))
                .stream()
                .map(draft -> view(draft, draft.getCurrentVersion(), List.of()))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<PracticeProposalDTO> proposals(WorkspaceContext ctx) {
        var proposals = versionRows.proposals(ctx.id());
        // Only the requester can open a trial. Other admins can see that the version ran.
        var finished = trials.finished(
                ctx.id(),
                proposals.stream()
                        .map(PracticeVersionRepository.Proposal::getVersionId)
                        .collect(Collectors.toSet()),
                SecurityUtils.getCurrentAccountId().orElseThrow());
        return proposals.stream()
                .map(row -> proposal(row, finished.get(row.getVersionId())))
                .toList();
    }

    private PracticeProposalDTO proposal(
            PracticeVersionRepository.Proposal row, PracticeTrials.@Nullable FinishedTrial trial) {
        return new PracticeProposalDTO(
                row.getSlug(),
                PracticeState.valueOf(row.getState()),
                mapper.readValue(row.getDefinition(), PracticeDefinition.class),
                Long.toString(row.getVersionId()),
                row.getNumber(),
                Long.toString(row.getCurrentId()),
                trial != null,
                trial == null ? null : trial.ownTrialId());
    }

    /**
     * Takes a proposal out of {@link #proposals} for every admin. The version and its trials stay, and saving the same
     * definition again brings it back. Only a tried version is a proposal of a practice in use, so this refuses the
     * current version, an earlier one and a draft.
     */
    @Transactional
    public void dismissProposal(WorkspaceContext ctx, long versionId) {
        var version = versionRows
                .findByIdAndWorkspaceId(versionId, ctx.id())
                .orElseThrow(() -> new EntityNotFoundException("Proposal", String.valueOf(versionId)));
        if (!version.isTried())
            throw new InvalidInputException("Only a proposal for a practice in use can be dismissed.");
        boolean dismissedBefore = versionRows.dismissProposal(ctx.id(), versionId) == 0;
        audit.record(ConfigAuditEntry.updated(
                ConfigAuditEntityType.PRACTICE_DEFINITION,
                version.getPractice().getId(),
                ctx.id(),
                new PracticeProposalSnapshot(version.getNumber(), dismissedBefore),
                new PracticeProposalSnapshot(version.getNumber(), true)));
    }

    @Transactional
    public void activate(WorkspaceContext ctx, String slug, @Nullable String expectedVersionId) {
        drafts.withDrafts(() -> practices.activate(ctx, slug, expectedVersionId));
    }

    @Transactional
    public void activateAfterTrial(WorkspaceContext ctx, String slug) {
        var practice = drafts.withDrafts(() -> practices.activate(ctx, slug, null));
        long version = Objects.requireNonNull(practice.getCurrentVersion().getId());
        // The refusal takes the activation back with the transaction.
        if (!trials.finished(
                        ctx.id(),
                        Set.of(version),
                        SecurityUtils.getCurrentAccountId().orElseThrow())
                .containsKey(version))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "TRIAL_REQUIRED. Run try_practice on the current draft version and wait for a result before putting it in use.");
    }

    @Transactional
    public void delete(WorkspaceContext ctx, String slug) {
        // Under the lock of activation, so the trials of a practice in use stay.
        if (workspaces.findByIdForUpdate(ctx.id()).isEmpty())
            throw new EntityNotFoundException("Workspace", ctx.slug());
        drafts.find(ctx.id(), slug)
                .filter(practice -> practice.getState() == PracticeState.DRAFT)
                .ifPresent(draft -> trials.deleteAll(ctx.id(), draft.getId()));
        drafts.withDrafts(() -> {
            practices.deleteDraft(ctx, slug);
            return slug;
        });
    }

    private PracticeDraftDTO view(Practice practice, PracticeVersion version, List<PracticeFileProblemDTO> warnings) {
        var group = practice.getGroup();
        return new PracticeDraftDTO(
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
