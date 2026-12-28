package de.tum.cit.aet.hephaestus.practices.practice;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.accounts.auditlog.AuditLog;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.errors.PreconditionFailedException;
import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.ReviewedByKind;
import de.tum.cit.aet.hephaestus.practices.practice.dto.ChangePracticeSendingRequestDTO;
import de.tum.cit.aet.hephaestus.practices.practice.dto.CreatePracticeRequestDTO;
import de.tum.cit.aet.hephaestus.practices.practice.dto.UpdatePracticeRequestDTO;
import de.tum.cit.aet.hephaestus.practices.practice.feedbackmode.FeedbackModeResolver;
import de.tum.cit.aet.hephaestus.practices.practice.settings.PracticeSettingsService;
import de.tum.cit.aet.hephaestus.practices.spi.WorkspaceReviewDefaultsProvider;
import de.tum.cit.aet.hephaestus.practices.version.CatalogPracticeDocument;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersion;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.version.StalePracticeVersionException;
import de.tum.cit.aet.hephaestus.practices.version.WorkflowPin;
import de.tum.cit.aet.hephaestus.practices.version.WorkflowVersionService;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import jakarta.validation.Valid;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;
import tools.jackson.databind.json.JsonMapper;

@Service
@Validated
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PracticeService {
    private final PracticeRepository practices;
    private final PracticeGroupService placement;
    private final WorkspaceQueries workspaces;
    private final PracticeVersionService versions;
    private final WorkspaceReviewDefaultsProvider defaults;
    private final AuditLog audit;
    private final JsonMapper mapper;
    private final Clock clock;
    private final ObjectProvider<WorkflowVersionService> packages;
    private final ObjectProvider<PracticeSettingsService> settings;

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
                state,
                null);
    }

    @Transactional
    public Practice createPracticeFromCatalog(WorkspaceContext ctx, String slug, CatalogPracticeDocument document) {
        var folder = document.workflow();
        var pin = folder == null
                ? null
                : new WorkflowPin(
                        packages.getObject().save(ctx.id(), folder.key(), folder.files(), null), folder.practice());
        return create(
                ctx,
                slug,
                document.kind(),
                document.definition(),
                document.groupSlug(),
                null,
                SecurityUtils.getCurrentAccountId().orElse(null),
                document,
                PracticeState.ACTIVE,
                pin);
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
            PracticeState state,
            @Nullable WorkflowPin workflow) {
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
                catalogDocument == null ? null : slug,
                workflow));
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
        var current = versions.definitionOf(practice.getCurrentVersion());
        if (fromClient
                && (definition.changesCriteriaOf(current)
                        || !definition.reviewedBy().equals(current.reviewedBy()))) {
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
    public void changeSending(WorkspaceContext ctx, ChangePracticeSendingRequestDTO request) {
        lock(ctx);
        if (!settings.getObject().get(ctx).etag().equals(request.settingsEtag())) {
            throw new PreconditionFailedException();
        }
        var byId = practices.findAllForCatalog(ctx.id()).stream()
                .collect(Collectors.toMap(practice -> practice.getId().toString(), Function.identity()));
        var seen = new HashSet<String>();
        for (var change : request.changes()) {
            String id = change.practiceId();
            if (!seen.add(id)) throw new InvalidInputException("Choose each practice once.");
            var practice = byId.get(id);
            if (practice == null) throw new EntityNotFoundException("Practice", id);
            var before = usageOf(practice);
            var group = practice.getGroup();
            @Nullable String groupSlug = group == null ? null : group.getSlug();
            if (!before.equals(usageOf(change.expected())) || !Objects.equals(groupSlug, change.groupSlug())) {
                throw new PreconditionFailedException();
            }
            saveUsage(ctx, practice, before, usageOf(change.next()));
        }
    }

    private static PracticeUsageSnapshot usageOf(Practice practice) {
        return new PracticeUsageSnapshot(
                practice.getFeedbackMode(), practice.isWorkCopyEnabled(), practice.isSendingDecided());
    }

    private static PracticeUsageSnapshot usageOf(ChangePracticeSendingRequestDTO.Settings settings) {
        return new PracticeUsageSnapshot(settings.mode(), settings.workCopyEnabled(), settings.decided());
    }

    private void saveUsage(
            WorkspaceContext ctx, Practice practice, PracticeUsageSnapshot before, PracticeUsageSnapshot after) {
        practice.setFeedbackMode(after.feedbackMode());
        practice.setWorkCopyEnabled(after.workCopyEnabled());
        practice.setSendingDecided(after.sendingDecided());
        practices.save(practice);
        audit.record(ConfigAuditEntry.updated(
                ConfigAuditEntityType.PRACTICE_USAGE, practice.getId(), ctx.id(), before, after));
    }

    @Transactional
    public Practice setFeedbackMode(
            WorkspaceContext ctx, String slug, @Nullable FeedbackMode mode, @Nullable Boolean workCopyEnabled) {
        lock(ctx);
        Practice practice = getPractice(ctx, slug);
        var before = usageOf(practice);
        var after = new PracticeUsageSnapshot(
                mode, mode == null || (workCopyEnabled != null ? workCopyEnabled : before.workCopyEnabled()), true);
        saveUsage(ctx, practice, before, after);
        return practice;
    }

    public List<Practice> listMemberPractices(WorkspaceContext ctx) {
        var mode = defaults.rawDefaultFeedbackMode(ctx.id());
        return practices.findAllForCatalog(ctx.id()).stream()
                .filter(PracticeService::isShownToMembers)
                .filter(practice -> !practice.isStopped())
                .filter(practice -> FeedbackModeResolver.effectiveModeOf(practice, mode) != FeedbackMode.OFF)
                .toList();
    }

    public Practice getMemberPractice(WorkspaceContext ctx, long id) {
        return practices
                .findByIdAndWorkspaceId(id, ctx.id())
                .filter(PracticeService::isShownToMembers)
                .orElseThrow(() -> new EntityNotFoundException("Practice", Long.toString(id)));
    }

    public Practice getPracticeForAdmin(WorkspaceContext ctx, long id) {
        return practices
                .findWithDraftsByIdAndWorkspaceId(id, ctx.id())
                .orElseThrow(() -> new EntityNotFoundException("Practice", Long.toString(id)));
    }

    public List<Practice> listPracticePagesForAdmin(WorkspaceContext ctx) {
        return practices.findAllForCatalogWithDrafts(ctx.id());
    }

    static boolean isShownToMembers(Practice practice) {
        return practice.getGroup() == null || practice.getGroup().isShownToPeople();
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

    /**
     * A draft practice to try (ADR 0118 decision 7): no event, schedule, scan or request selects it. The package
     * checks the practice; null for none.
     */
    @Transactional
    public Practice createDraft(
            WorkspaceContext ctx, String slug, CatalogPracticeDocument document, @Nullable WorkflowPin workflow) {
        return create(
                ctx,
                slug,
                document.kind(),
                document.definition(),
                document.groupSlug(),
                null,
                SecurityUtils.getCurrentAccountId().orElse(null),
                null,
                PracticeState.DRAFT,
                workflow);
    }

    /** A draft practice takes the folder as its next, current version. The package checks it; null for none. */
    @Transactional
    public PracticeVersion updateDraft(
            WorkspaceContext ctx, Practice draft, CatalogPracticeDocument document, @Nullable WorkflowPin workflow) {
        lock(ctx);
        var before = PracticeDefinitionSnapshot.of(draft, mapper);
        var version = versions.appendWithWorkflow(
                draft,
                document.definition(),
                workflow,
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
        if (practice.getCurrentVersion().getWorkflow() != null)
            throw new InvalidInputException("Publish this practice first. A workflow package checks it.");
        requireNoScript(practice);
        makeCurrent(ctx, practice, practice.getCurrentVersion());
        return practice;
    }

    /**
     * Makes this version the current one of its practice. A draft practice comes into use with it, in feedback mode Off
     * and after the others in its group. The caller holds the workspace and has decided that the version may be used.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void putInUse(WorkspaceContext ctx, Practice practice, PracticeVersion version) {
        makeCurrent(ctx, practice, version);
    }

    /** Refuses a practice whose version still needs a script. Only a new version starts it again. */
    private void requireNoScript(Practice practice) {
        var version = practice.getCurrentVersion();
        if (version.hasScript())
            throw new PracticeChangeRefusedException(
                    PracticeChangeRefusedException.Reason.CANNOT_RUN,
                    practice.getSlug(),
                    PracticeVersionStatuses.whyItCannotRun(version));
    }

    private void makeCurrent(WorkspaceContext ctx, Practice practice, PracticeVersion version) {
        var before = PracticeDefinitionSnapshot.of(practice, mapper);
        practice.setCurrentVersion(version);
        if (practice.getState() == PracticeState.DRAFT) {
            practice.activate();
            practice.setFeedbackMode(FeedbackMode.OFF);
            var group = practice.getGroup();
            practice.setPosition(
                    practices.findMaxPositionWithDrafts(ctx.id(), group == null ? null : group.getId()) + 1);
        }
        practices.save(practice);
        record(ctx, practice, before);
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
            else {
                requireNoScript(practice);
                practice.resume();
            }
            practices.save(practice);
        }
        record(ctx, practice, before);
        return practice;
    }

    private Practice getWithDrafts(WorkspaceContext ctx, String slug) {
        return practices
                .findWithDraftsByWorkspaceIdAndSlug(ctx.id(), slug)
                .orElseThrow(() -> new EntityNotFoundException("Practice", slug));
    }

    static void requireDraft(Practice practice) {
        if (practice.getState() != PracticeState.DRAFT)
            throw ProblemType.PRACTICE_NOT_A_DRAFT.conflict("This practice is in use, not a draft.", null);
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
