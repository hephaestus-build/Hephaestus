package de.tum.cit.aet.hephaestus.learning.practice;

import de.tum.cit.aet.hephaestus.learning.contract.PracticeTrialState;
import de.tum.cit.aet.hephaestus.learning.contract.PracticeTrials;
import de.tum.cit.aet.hephaestus.learning.practice.dto.CreatePracticeRequestDTO;
import de.tum.cit.aet.hephaestus.learning.practice.dto.PracticeDraftDTO;
import de.tum.cit.aet.hephaestus.learning.practice.dto.PracticeProposalDTO;
import de.tum.cit.aet.hephaestus.learning.practice.dto.SavePracticeDraftRequestDTO;
import de.tum.cit.aet.hephaestus.learning.practice.dto.SavePracticeDraftRequestDTO.WorkflowBaseDTO;
import de.tum.cit.aet.hephaestus.learning.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersion;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.learning.version.WorkflowDrafts;
import de.tum.cit.aet.hephaestus.learning.version.dto.PracticeFileProblemDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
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
@OwnerScope.StoredOwnerOperation
@ConditionalOnServerRole
@RequiredArgsConstructor
public class PracticeDraftService {
    private final OwnerScope owners;
    private final PracticeDeletionTags tags;
    private final WorkspaceQueries workspaces;
    private final PracticeVersionRepository versionRows;
    private final JsonMapper mapper;
    private final PracticeService practices;
    private final PracticeVersionService versions;
    private final PracticeDraftRequests requests;
    private final WorkflowDrafts workflows;
    private final PracticeChanges changes;
    private final Optional<RuntimeClient> runtime;
    private final AuditLog audit;
    private final PracticeTrials trials;

    @Transactional
    public PracticeDraftDTO create(WorkspaceContext ctx, CreatePracticeRequestDTO input) {
        var practice = practices.createPractice(ctx, input, PracticeState.DRAFT);
        return view(practice, practice.getCurrentVersion(), List.of());
    }

    /** Saves a folder. Not in a transaction: {@link PracticeChanges} reads the practice under its own lock. */
    public PracticeDraftDTO save(
            WorkspaceContext ctx, String slug, Map<String, String> folder, @Nullable Long expectedVersionId) {
        return save(ctx, requests.folder(ctx, slug, folder, expectedVersionId, List.of()), null)
                .getFirst();
    }

    /** Saves a folder or an edit, and the same workflow package for the shared practices: all of them or none. */
    public List<PracticeDraftDTO> save(WorkspaceContext ctx, String slug, SavePracticeDraftRequestDTO request) {
        var folder = request.files();
        if (folder == null) {
            if (request.workflowBase() != null)
                throw new InvalidInputException("Send workflowBase with the files of a workflow.");
            return save(ctx, requests.edit(ctx, slug, request), null);
        }
        if (request.definition() != null
                || request.instructions() != null
                || request.workflow() != null
                || request.baseVersionId() != null)
            throw new InvalidInputException("Send the files of a folder or an edit of a version, not both.");
        var expected = request.expectedVersionId();
        return save(
                ctx,
                requests.folder(
                        ctx,
                        slug,
                        folder,
                        expected == null ? null : Long.valueOf(expected),
                        request.shared() == null ? List.of() : request.shared()),
                request.workflowBase());
    }

    /** Refuses a slug that this workspace has neither in use nor as a draft. */
    public void requirePractice(WorkspaceContext ctx, String slug) {
        requests.find(ctx, slug);
    }

    private List<PracticeDraftDTO> save(
            WorkspaceContext ctx, PracticeDraftRequests.Read read, @Nullable WorkflowBaseDTO base) {
        PracticeChanges.Compiled compiled = null;
        if (runtime.isPresent() && read.drafts().getFirst().check() instanceof PracticeChanges.Check.Packaged pkg) {
            var folder = pkg.folder();
            String source = folder.files().get("workflow.ts");
            if (folder.files().size() != 1 || source == null)
                throw new InvalidInputException("Put the workflow in workflow.ts.");
            if (source.length() > 262_144)
                throw new InvalidInputException("Keep workflow.ts within 262,144 characters.");
            long account = PersonAct.fromPrincipal().requireSelf();
            var kinds = read.drafts().stream()
                    .map(draft -> draft.document().kind().value())
                    .collect(Collectors.toSet());
            compiled = new PracticeChanges.Compiled(
                    account,
                    base,
                    runtime.orElseThrow()
                            .compile(
                                    ctx.id(),
                                    account,
                                    folder.key(),
                                    source,
                                    null,
                                    workflows.declarations(ctx.id(), kinds, source)));
        } else if (base != null) throw new InvalidInputException("Send workflowBase with the files of a workflow.");
        var saved = changes.save(ctx, read.drafts(), compiled);
        return IntStream.range(0, saved.size())
                .mapToObj(i ->
                        view(saved.get(i).practice(), saved.get(i).version(), i == 0 ? read.warnings() : List.of()))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<PracticeProposalDTO> proposals(WorkspaceContext ctx) {
        owners.ofWorkspaceJob(ctx.id());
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
                                .map(answer -> proposal(row, answer, histories))
                                .stream())
                .toList();
    }

    private Map<Long, PracticeTrials.Tried> tried(WorkspaceContext ctx, Set<Long> versionIds) {
        return trials.tried(ctx.id(), versionIds);
    }

    private PracticeProposalDTO proposal(
            PracticeVersionRepository.Proposal row, PracticeTrials.Tried tried, Map<Long, String> histories) {
        var state = PracticeState.valueOf(row.getState());
        var definition = mapper.readValue(row.getDefinition(), PracticeDefinition.class);
        return new PracticeProposalDTO(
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
                tried.trialId());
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
        if (!version.isProposed()
                || !versionRows.findUsed(ctx.id(), Set.of(versionId)).isEmpty())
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
