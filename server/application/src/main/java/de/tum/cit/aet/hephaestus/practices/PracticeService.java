package de.tum.cit.aet.hephaestus.practices;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditPort;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.practices.catalog.CatalogPracticeDocument;
import de.tum.cit.aet.hephaestus.practices.dto.CreatePracticeRequestDTO;
import de.tum.cit.aet.hephaestus.practices.dto.PracticeFileProblemDTO;
import de.tum.cit.aet.hephaestus.practices.dto.UpdatePracticeRequestDTO;
import de.tum.cit.aet.hephaestus.practices.model.Practice;
import de.tum.cit.aet.hephaestus.practices.model.PracticeGroup;
import de.tum.cit.aet.hephaestus.practices.model.PracticeState;
import de.tum.cit.aet.hephaestus.practices.model.PracticeVersion;
import de.tum.cit.aet.hephaestus.practices.review.feedbackmode.FeedbackModeResolver;
import de.tum.cit.aet.hephaestus.practices.spi.PracticeEditedIn;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewedByKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.redaction.TeamRedactionLock;
import de.tum.cit.aet.hephaestus.workspaces.review.WorkspaceReviewDefaultsProvider;
import de.tum.cit.aet.hephaestus.workspaces.review.setup.TeamReviewSetupService;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackMode;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import jakarta.validation.Valid;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

@Service
@Validated
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PracticeService {
    private final PracticeRepository practices;
    private final PracticeGroupRepository groups;
    private final PracticeGroupService placement;
    private final WorkspaceQueries workspaces;
    private final PracticeVersionService versions;
    private final WorkspaceReviewDefaultsProvider defaults;
    private final ConfigAuditPort audit;
    private final JsonMapper mapper;
    private final PracticeDrafts drafts;
    private final TeamRedactionLock redaction;
    private final ObjectProvider<TeamReviewSetupService> teamSetups;
    private final Clock clock;

    public List<Practice> listPractices(WorkspaceContext ctx, @Nullable FeedbackMode feedbackMode) {
        var mode = defaults.rawDefaultFeedbackMode(ctx.id());
        return practices.findAllForCatalog(ctx.id()).stream()
                .filter(practice ->
                        feedbackMode == null || FeedbackModeResolver.effectiveModeOf(practice, mode) == feedbackMode)
                .toList();
    }

    public List<Practice> listReviewedPractices(WorkspaceContext ctx) {
        return practices.findAllForCatalog(ctx.id()).stream()
                .filter(practice -> !practice.isStopped())
                .filter(practice -> versions.definitionOf(practice.getCurrentVersion())
                                .reviewedBy()
                                .by()
                        == ReviewedByKind.HEPHAESTUS)
                .toList();
    }

    public Practice getPractice(WorkspaceContext ctx, String slug) {
        return practices
                .findByWorkspaceIdAndSlug(ctx.id(), slug)
                .orElseThrow(() -> new EntityNotFoundException("Practice", slug));
    }

    @Transactional
    public Practice createPractice(WorkspaceContext ctx, @Valid CreatePracticeRequestDTO request, PracticeState state) {
        return create(
                ctx,
                request.slug(),
                new ItemKind(request.kind()),
                request.definition().toDefinition(),
                request.groupSlug(),
                request.position(),
                null,
                SecurityUtils.getCurrentAccountId().orElseThrow(),
                null,
                state,
                null);
    }

    @Transactional
    public Practice createPracticeFromCatalog(WorkspaceContext ctx, String slug, CatalogPracticeDocument document) {
        return create(
                ctx,
                slug,
                document.kind(),
                document.definition(),
                document.groupSlug(),
                null,
                null,
                SecurityUtils.getCurrentAccountId().orElse(null),
                document,
                PracticeState.ACTIVE,
                null);
    }

    private Practice create(
            WorkspaceContext ctx,
            String slug,
            ItemKind kind,
            PracticeDefinition definition,
            @Nullable String groupSlug,
            @Nullable Integer position,
            @Nullable FeedbackMode mode,
            @Nullable Long creator,
            @Nullable CatalogPracticeDocument catalogDocument,
            PracticeState state,
            @Nullable String sourceCommit) {
        lock(ctx);
        // A draft practice holds its slug too.
        if (drafts.withDrafts(() -> practices.existsByWorkspaceIdAndSlug(ctx.id(), slug)))
            throw new PracticeSlugConflictException("This practice slug already exists.");
        if (!slug.matches("[a-z0-9]+(?:-[a-z0-9]+)*") || slug.length() > 64)
            throw new InvalidInputException("Use a lowercase practice slug with single hyphens.");
        PracticeGroup group = group(ctx, groupSlug);
        Long groupId = group == null ? null : group.getId();
        int order = position == null ? practices.findMaxPosition(ctx.id(), groupId) + 1 : position;
        if (order < 0) throw new InvalidInputException("Use a nonnegative position.");
        Practice practice = versions.create(new PracticeVersionService.NewPractice(
                ctx.id(),
                slug,
                kind,
                definition,
                groupId,
                order,
                creator,
                state,
                sourceCommit,
                catalogDocument == null ? null : slug));
        practice.setFeedbackMode(mode);
        // A practice read from a commit of the practice repository is edited there.
        if (sourceCommit != null) practice.setEditedIn(PracticeEditedIn.REPOSITORY);
        if (catalogDocument != null) {
            practice.setCatalogSlug(slug);
            practice.setCatalogBase(catalogDocument);
        }
        practices.save(practice);
        audit.record(ConfigAuditEntry.created(
                ConfigAuditEntityType.PRACTICE_DEFINITION,
                practice.getId(),
                ctx.id(),
                PracticeDefinitionSnapshot.of(practice, mapper)));
        return practice;
    }

    @Transactional
    public Practice updatePractice(WorkspaceContext ctx, String slug, @Valid UpdatePracticeRequestDTO request) {
        return update(ctx, slug, request, false).practice();
    }

    public record ClientEdit(Practice practice, @Nullable String proposedVersionId) {}

    @Transactional
    public ClientEdit updateFromClient(WorkspaceContext ctx, String slug, @Valid UpdatePracticeRequestDTO request) {
        return update(ctx, slug, request, true);
    }

    private ClientEdit update(WorkspaceContext ctx, String slug, UpdatePracticeRequestDTO request, boolean fromClient) {
        lock(ctx);
        Practice practice = getPractice(ctx, slug);
        PracticeEditing.requireEditedInHephaestus(practice);
        long expectedVersionId = Long.parseLong(request.expectedVersionId());
        if (expectedVersionId
                != Objects.requireNonNull(practice.getCurrentVersion().getId())) {
            throw new StalePracticeVersionException(
                    Objects.requireNonNull(practice.getCurrentVersion().getId()).toString());
        }
        var definition = versions.asEdit(practice, request.definition().toDefinition());
        var actor = SecurityUtils.getCurrentAccountId().orElseThrow();
        if (fromClient && definition.changesCriteriaOf(versions.definitionOf(practice.getCurrentVersion()))) {
            var proposal = versions.tryOut(practice, definition, actor);
            recordUnchanged(ctx, practice);
            return new ClientEdit(practice, String.valueOf(proposal.getId()));
        }
        var before = PracticeDefinitionSnapshot.of(practice, mapper);
        versions.append(practice, definition, actor);
        if (request.placement() != null) {
            placement.bindWithinCallerTransaction(
                    ctx, practice, request.placement().groupSlug());
        }
        record(ctx, practice, before);
        return new ClientEdit(practice, null);
    }

    @Transactional
    public Practice setFeedbackMode(
            WorkspaceContext ctx, String slug, @Nullable FeedbackMode mode, @Nullable Boolean workCopyEnabled) {
        lock(ctx);
        Practice practice = getPractice(ctx, slug);
        var before = new PracticeUsageSnapshot(practice.getFeedbackMode(), practice.isWorkCopyEnabled());
        practice.setFeedbackMode(mode);
        // An override that sets no mode has no switch of its own, so a reset also turns its switch back on.
        if (mode == null) practice.setWorkCopyEnabled(true);
        else if (workCopyEnabled != null) practice.setWorkCopyEnabled(workCopyEnabled);
        practices.save(practice);
        audit.record(ConfigAuditEntry.updated(
                ConfigAuditEntityType.PRACTICE_USAGE,
                practice.getId(),
                ctx.id(),
                before,
                new PracticeUsageSnapshot(practice.getFeedbackMode(), practice.isWorkCopyEnabled())));
        return practice;
    }

    @Transactional
    public List<Practice> movePractice(
            WorkspaceContext ctx, String slug, @Nullable String groupSlug, @PositiveOrZero int position) {
        lock(ctx);
        Practice practice = getPractice(ctx, slug);
        var before = PracticeDefinitionSnapshot.of(practice, mapper);
        PracticeGroup destination = group(ctx, groupSlug);
        Long oldGroup = practice.getGroup() == null ? null : practice.getGroup().getId();
        if (!Objects.equals(oldGroup, destination == null ? null : destination.getId()))
            PracticeEditing.requireEditedInHephaestus(practice);
        practice.setGroup(destination);
        List<Practice> peers = new ArrayList<>(practices.findAllForCatalog(ctx.id()).stream()
                .filter(peer -> !peer.getId().equals(practice.getId())
                        && Objects.equals(
                                peer.getGroup() == null ? null : peer.getGroup().getId(),
                                destination == null ? null : destination.getId()))
                .toList());
        peers.add(Math.min(position, peers.size()), practice);
        resequence(peers);
        if (!Objects.equals(oldGroup, destination == null ? null : destination.getId())) {
            resequence(practices.findAllForCatalog(ctx.id()).stream()
                    .filter(peer -> Objects.equals(
                            peer.getGroup() == null ? null : peer.getGroup().getId(), oldGroup))
                    .toList());
        }
        record(ctx, practice, before);
        return practices.findAllForCatalog(ctx.id());
    }

    private void resequence(List<Practice> rows) {
        for (int i = 0; i < rows.size(); i++) {
            rows.get(i).setPosition(i);
            practices.save(rows.get(i));
        }
    }

    /** A draft practice to try (ADR 0118 decision 7): no event, schedule, scan or request selects it. */
    @Transactional
    public Practice createDraft(WorkspaceContext ctx, String slug, CatalogPracticeDocument document) {
        return create(
                ctx,
                slug,
                document.kind(),
                document.definition(),
                document.groupSlug(),
                null,
                null,
                SecurityUtils.getCurrentAccountId().orElse(null),
                null,
                PracticeState.DRAFT,
                null);
    }

    /** A draft practice takes the folder as its next, current version. Call it in a session that sees drafts. */
    @Transactional
    public PracticeVersion updateDraft(WorkspaceContext ctx, Practice draft, CatalogPracticeDocument document) {
        lock(ctx);
        var before = PracticeDefinitionSnapshot.of(draft, mapper);
        var version = versions.append(
                draft,
                document.definition(),
                SecurityUtils.getCurrentAccountId().orElse(null));
        draft.setGroup(group(ctx, document.groupSlug()));
        practices.save(draft);
        record(ctx, draft, before);
        return version;
    }

    /**
     * Puts a draft practice in use. It starts in feedback mode Off, so its first observations count for nobody until
     * an admin chooses a mode (ADR 0118 decision 5). A practice in use cannot become a draft again: {@link
     * #setState} stops it, and only one without review history can be removed.
     */
    @Transactional
    public Practice activate(WorkspaceContext ctx, String slug, @Nullable String expectedVersionId) {
        lock(ctx);
        Practice practice = draft(ctx, slug);
        long versionId = Objects.requireNonNull(practice.getCurrentVersion().getId());
        if (expectedVersionId != null && !expectedVersionId.equals(Long.toString(versionId)))
            throw new StalePracticeVersionException(Long.toString(versionId));
        var before = PracticeDefinitionSnapshot.of(practice, mapper);
        practice.activate();
        practice.setFeedbackMode(FeedbackMode.OFF);
        var group = practice.getGroup();
        practice.setPosition(practices.findMaxPosition(ctx.id(), group == null ? null : group.getId()) + 1);
        practices.save(practice);
        record(ctx, practice, before);
        return practice;
    }

    /**
     * Stops a practice in use, or resumes it. Neither changes its definition, so a practice that is edited in the
     * practice repository can be stopped here too, and it keeps its version, results, feedback mode and group. A
     * repeated call changes nothing: the audit recorder writes no row for an unchanged practice.
     */
    @Transactional
    public Practice setState(WorkspaceContext ctx, String slug, PracticeState state) {
        if (state == PracticeState.DRAFT)
            throw new InvalidInputException("A practice in use cannot become a draft again.");
        lock(ctx);
        Practice practice = getPractice(ctx, slug);
        var before = PracticeDefinitionSnapshot.of(practice, mapper);
        if (practice.getState() != state) {
            if (state == PracticeState.STOPPED) practice.stop(clock.instant().truncatedTo(ChronoUnit.MICROS));
            else practice.resume();
            practices.save(practice);
        }
        record(ctx, practice, before);
        return practice;
    }

    /**
     * Deletes a draft practice whose trials the caller has deleted ({@link PracticeDraftService#delete}). A draft has
     * no observation, so nothing else refers to it, and deleting it can never lose history.
     */
    @Transactional
    public void deleteDraft(WorkspaceContext ctx, String slug) {
        lock(ctx);
        Practice practice = draft(ctx, slug);
        audit.record(ConfigAuditEntry.deleted(
                ConfigAuditEntityType.PRACTICE_DEFINITION,
                practice.getId(),
                ctx.id(),
                PracticeDefinitionSnapshot.of(practice, mapper)));
        redaction.take(TeamRedactionLock.Taker.PRACTICE_DELETE);
        practices.delete(practice);
        practices.flush();
    }

    /**
     * Moves a practice to the practice repository (ADR 0118): from now on its folder on the default branch is its
     * source. When the folder's definition differs from the current version, it becomes the next version, with the
     * commit it was read at. History, observations, the feedback mode and the position stay. The caller has read a
     * valid folder, so the next sync of the repository finds the practice there. A sync applies a later folder of a
     * practice edited in the repository the same way.
     */
    @Transactional
    public Practice moveToRepository(
            WorkspaceContext ctx, String slug, CatalogPracticeDocument document, String commit) {
        lock(ctx);
        Practice practice = getPractice(ctx, slug);
        if (!practice.getKind().equals(document.kind()))
            throw new InvalidInputException(
                    "A practice keeps the kind of work that it reviews, and its folder names another kind.");
        var before = PracticeDefinitionSnapshot.of(practice, mapper);
        if (!versions.isCurrent(practice, document.definition()))
            versions.append(
                    practice,
                    document.definition(),
                    SecurityUtils.getCurrentAccountId().orElse(null),
                    commit);
        var groupSlug = document.groupSlug();
        var group = groupSlug == null
                ? null
                : groups.findByWorkspaceIdAndSlug(ctx.id(), groupSlug)
                        .orElseThrow(() -> new PracticeFolderInvalidException(List.of(new PracticeFileProblemDTO(
                                PracticeFiles.PRACTICE,
                                null,
                                null,
                                PracticeFileProblemDTO.UNKNOWN_GROUP,
                                "This workspace has no group " + groupSlug + ". Create it, or remove it from the"
                                        + " folder."))));
        if (!Objects.equals(
                practice.getGroup() == null ? null : practice.getGroup().getId(),
                group == null ? null : group.getId())) {
            practice.setGroup(group);
            practice.setPosition(practices.findMaxPosition(ctx.id(), group == null ? null : group.getId()) + 1);
        }
        practice.setEditedIn(PracticeEditedIn.REPOSITORY);
        practices.save(practice);
        record(ctx, practice, before);
        return practice;
    }

    /**
     * Edit in Hephaestus: the practice keeps its current version and becomes editable in the consoles again. Later
     * changes to its folder no longer reach it. It reverses {@link #moveToRepository}.
     */
    @Transactional
    public Practice moveToHephaestus(WorkspaceContext ctx, String slug) {
        lock(ctx);
        Practice practice = getPractice(ctx, slug);
        var before = PracticeDefinitionSnapshot.of(practice, mapper);
        practice.setEditedIn(PracticeEditedIn.HEPHAESTUS);
        practices.save(practice);
        record(ctx, practice, before);
        return practice;
    }

    /** Unsetting the practice repository moves every practice edited there back to Hephaestus. Nothing is deleted. */
    @Transactional
    public void moveAllToHephaestus(WorkspaceContext ctx) {
        lock(ctx);
        for (Practice practice : practices.findEditedIn(ctx.id(), PracticeEditedIn.REPOSITORY)) {
            var before = PracticeDefinitionSnapshot.of(practice, mapper);
            practice.setEditedIn(PracticeEditedIn.HEPHAESTUS);
            practices.save(practice);
            record(ctx, practice, before);
        }
    }

    /**
     * Sync of the practice repository: a valid folder whose slug the workspace lacks becomes a practice edited there,
     * with the folder as version 1. It starts in feedback mode Off, so nobody sees its observations until an admin
     * chooses a mode (ADR 0118 decision 5). The caller has checked that the folder's group exists.
     */
    @Transactional
    public Practice createFromRepository(
            WorkspaceContext ctx, String slug, CatalogPracticeDocument document, String commit) {
        return create(
                ctx,
                slug,
                document.kind(),
                document.definition(),
                document.groupSlug(),
                null,
                FeedbackMode.OFF,
                SecurityUtils.getCurrentAccountId().orElse(null),
                null,
                PracticeState.ACTIVE,
                commit);
    }

    /**
     * Sync of the practice repository: the folder of a draft practice reached the default branch, so the repository
     * takes the draft over. The folder becomes the next version, with the commit, even when it equals the draft's
     * current one: a tried version keeps its review digest, so its trials still match. The practice is put in use with
     * feedback mode Off and is edited in the repository from now on. A draft has no observation, so nothing is lost.
     */
    @Transactional
    public Practice takeOverDraft(
            WorkspaceContext ctx, Practice draft, CatalogPracticeDocument document, String commit) {
        lock(ctx);
        return drafts.withDrafts(() -> {
            var before = PracticeDefinitionSnapshot.of(draft, mapper);
            versions.append(
                    draft,
                    document.definition(),
                    SecurityUtils.getCurrentAccountId().orElse(null),
                    commit);
            var group = group(ctx, document.groupSlug());
            draft.setGroup(group);
            draft.activate();
            draft.setFeedbackMode(FeedbackMode.OFF);
            draft.setEditedIn(PracticeEditedIn.REPOSITORY);
            draft.setPosition(practices.findMaxPosition(ctx.id(), group == null ? null : group.getId()) + 1);
            practices.save(draft);
            record(ctx, draft, before);
            return draft;
        });
    }

    private Practice draft(WorkspaceContext ctx, String slug) {
        Practice practice =
                drafts.find(ctx.id(), slug).orElseThrow(() -> new EntityNotFoundException("Practice", slug));
        if (practice.getState() != PracticeState.DRAFT)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This practice is in use, not a draft.");
        return practice;
    }

    @Transactional
    public void deletePractice(WorkspaceContext ctx, String slug) {
        lock(ctx);
        Practice practice = getPractice(ctx, slug);
        PracticeEditing.requireEditedInHephaestus(practice);
        teamSetups.getObject().beforePracticeDeletion(ctx.id(), practice.getId());
        audit.record(ConfigAuditEntry.deleted(
                ConfigAuditEntityType.PRACTICE_DEFINITION,
                practice.getId(),
                ctx.id(),
                PracticeDefinitionSnapshot.of(practice, mapper)));
        // The delete cascades into the practice's team guidance, whose triggers redact the team messages that rest on
        // it: the team redaction lock comes before that statement locks a revision.
        redaction.take(TeamRedactionLock.Taker.PRACTICE_DELETE);
        try {
            practices.delete(practice);
            practices.flush();
        } catch (DataIntegrityViolationException exception) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "This practice has recorded review history and cannot be deleted. Use Stop instead.",
                    exception);
        }
    }

    private @Nullable PracticeGroup group(WorkspaceContext ctx, @Nullable String slug) {
        return slug == null
                ? null
                : groups.findByWorkspaceIdAndSlug(ctx.id(), slug)
                        .orElseThrow(() -> new EntityNotFoundException("Practice group", slug));
    }

    private void lock(WorkspaceContext ctx) {
        if (workspaces.findByIdForUpdate(ctx.id()).isEmpty())
            throw new EntityNotFoundException("Workspace", ctx.slug());
    }

    /**
     * Records that a request on this practice changed no configuration in effect: a version tried beside the current
     * one is never current, so the audit recorder writes no row for it.
     */
    public void recordUnchanged(WorkspaceContext ctx, Practice practice) {
        var snapshot = PracticeDefinitionSnapshot.of(practice, mapper);
        audit.record(ConfigAuditEntry.updated(
                ConfigAuditEntityType.PRACTICE_DEFINITION, practice.getId(), ctx.id(), snapshot, snapshot));
    }

    private void record(WorkspaceContext ctx, Practice practice, PracticeDefinitionSnapshot before) {
        audit.record(ConfigAuditEntry.updated(
                ConfigAuditEntityType.PRACTICE_DEFINITION,
                practice.getId(),
                ctx.id(),
                before,
                PracticeDefinitionSnapshot.of(practice, mapper)));
    }
}
