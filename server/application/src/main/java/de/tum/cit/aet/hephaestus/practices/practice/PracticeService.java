package de.tum.cit.aet.hephaestus.practices.practice;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditPort;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.practices.contract.DraftErasure;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeDeletion;
import de.tum.cit.aet.hephaestus.practices.contract.ReviewedByKind;
import de.tum.cit.aet.hephaestus.practices.practice.dto.CreatePracticeRequestDTO;
import de.tum.cit.aet.hephaestus.practices.practice.dto.UpdatePracticeRequestDTO;
import de.tum.cit.aet.hephaestus.practices.practice.feedbackmode.FeedbackModeResolver;
import de.tum.cit.aet.hephaestus.practices.spi.WorkspaceReviewDefaultsProvider;
import de.tum.cit.aet.hephaestus.practices.version.CatalogPracticeDocument;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersion;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.version.StalePracticeVersionException;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.redaction.TeamRedactionLock;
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
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;
import tools.jackson.databind.json.JsonMapper;

@Service
@Validated
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PracticeService {
    private final PracticeDeletionTags tags;
    private final PracticeRepository practices;
    private final ObjectProvider<DraftErasure> erasure;
    private final PracticeGroupService placement;
    private final WorkspaceQueries workspaces;
    private final PracticeVersionService versions;
    private final WorkspaceReviewDefaultsProvider defaults;
    private final ConfigAuditPort audit;
    private final JsonMapper mapper;
    private final TeamRedactionLock redaction;
    private final ObjectProvider<PracticeDeletion> deletion;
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
                SecurityUtils.getCurrentAccountId().orElseThrow(),
                null,
                state);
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
                SecurityUtils.getCurrentAccountId().orElse(null),
                document,
                PracticeState.ACTIVE);
    }

    private Practice create(
            WorkspaceContext ctx,
            String slug,
            ItemKind kind,
            PracticeDefinition definition,
            @Nullable String groupSlug,
            @Nullable Integer position,
            @Nullable Long creator,
            @Nullable CatalogPracticeDocument catalogDocument,
            PracticeState state) {
        lock(ctx);
        // A draft practice holds its slug too.
        if (practices.existsWithDraftsByWorkspaceIdAndSlug(ctx.id(), slug))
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
                catalogDocument == null ? null : slug));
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
        long expectedVersionId = Long.parseLong(request.expectedVersionId());
        if (expectedVersionId
                != Objects.requireNonNull(practice.getCurrentVersion().getId())) {
            throw new StalePracticeVersionException(
                    Objects.requireNonNull(practice.getCurrentVersion().getId()).toString());
        }
        var definition = versions.asEdit(practice, request.definition().toDefinition());
        var actor = SecurityUtils.getCurrentAccountId().orElseThrow();
        if (fromClient && definition.changesCriteriaOf(versions.definitionOf(practice.getCurrentVersion()))) {
            var proposal = versions.propose(practice, definition, actor);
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
                SecurityUtils.getCurrentAccountId().orElse(null),
                null,
                PracticeState.DRAFT);
    }

    /** A draft practice takes the folder as its next, current version. */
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
        Practice practice = getWithDrafts(ctx, slug);
        requireDraft(practice);
        long versionId = Objects.requireNonNull(practice.getCurrentVersion().getId());
        if (expectedVersionId != null && !expectedVersionId.equals(Long.toString(versionId)))
            throw new StalePracticeVersionException(Long.toString(versionId));
        var before = PracticeDefinitionSnapshot.of(practice, mapper);
        practice.activate();
        practice.setFeedbackMode(FeedbackMode.OFF);
        var group = practice.getGroup();
        practice.setPosition(practices.findMaxPositionWithDrafts(ctx.id(), group == null ? null : group.getId()) + 1);
        practices.save(practice);
        record(ctx, practice, before);
        return practice;
    }

    /**
     * Stops a practice in use, or resumes it. Neither changes its definition, so the practice keeps its version,
     * results, feedback mode and group. A repeated call changes nothing: the audit recorder writes no row for an
     * unchanged practice.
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

    @Transactional
    public void deleteDraft(WorkspaceContext ctx, String slug, @Nullable EntityTagPrecondition expected) {
        lock(ctx);
        var practice = getWithDrafts(ctx, slug);
        tags.checkPractice(ctx.id(), practice, expected);
        requireDraft(practice);
        erasure.getObject().deleteAll(ctx.id(), practice.getId());
        audit.record(ConfigAuditEntry.deleted(
                ConfigAuditEntityType.PRACTICE_DEFINITION,
                practice.getId(),
                ctx.id(),
                PracticeDefinitionSnapshot.of(practice, mapper)));
        redaction.take(TeamRedactionLock.Taker.PRACTICE_DELETE);
        practices.delete(practice);
        practices.flush();
    }

    private Practice getWithDrafts(WorkspaceContext ctx, String slug) {
        return practices
                .findWithDraftsByWorkspaceIdAndSlug(ctx.id(), slug)
                .orElseThrow(() -> new EntityNotFoundException("Practice", slug));
    }

    private static void requireDraft(Practice practice) {
        if (practice.getState() != PracticeState.DRAFT)
            throw ProblemType.PRACTICE_NOT_A_DRAFT.conflict("This practice is in use, not a draft.", null);
    }

    @Transactional
    public void deletePractice(WorkspaceContext ctx, String slug, @Nullable EntityTagPrecondition expected) {
        lock(ctx);
        Practice practice = getPractice(ctx, slug);
        tags.checkPractice(ctx.id(), practice, expected);
        deletion.getObject().beforePracticeDeletion(ctx.id(), practice.getId());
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
            throw ProblemType.PRACTICE_HAS_REVIEW_HISTORY.conflict(
                    "This practice has recorded review history and cannot be deleted. Use Stop instead.", exception);
        }
    }

    private @Nullable PracticeGroup group(WorkspaceContext ctx, @Nullable String slug) {
        return slug == null ? null : placement.getGroup(ctx, slug);
    }

    private void lock(WorkspaceContext ctx) {
        if (workspaces.findByIdForUpdate(ctx.id()).isEmpty())
            throw new EntityNotFoundException("Workspace", ctx.slug());
    }

    /**
     * Records that a request on this practice changed no configuration in effect: a version saved beside the current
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
