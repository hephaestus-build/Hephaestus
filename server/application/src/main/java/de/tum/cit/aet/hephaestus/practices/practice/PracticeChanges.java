package de.tum.cit.aet.hephaestus.practices.practice;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.accounts.auditlog.AuditLog;
import de.tum.cit.aet.hephaestus.accounts.auth.AccountReferenceService;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.catalog.CatalogLock;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeTrialState;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeTrials;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeChangeRefusedException.Reason;
import de.tum.cit.aet.hephaestus.practices.practice.dto.PracticeConflictDTO;
import de.tum.cit.aet.hephaestus.practices.practice.dto.SavePracticeDraftRequestDTO.WorkflowBaseDTO;
import de.tum.cit.aet.hephaestus.practices.version.CatalogPracticeDocument;
import de.tum.cit.aet.hephaestus.practices.version.FolderWorkflow;
import de.tum.cit.aet.hephaestus.practices.version.PracticePublication;
import de.tum.cit.aet.hephaestus.practices.version.PracticePublications;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersion;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.version.Publication;
import de.tum.cit.aet.hephaestus.practices.version.Publication.Expectation;
import de.tum.cit.aet.hephaestus.practices.version.Publication.TestState;
import de.tum.cit.aet.hephaestus.practices.version.WorkflowDrafts;
import de.tum.cit.aet.hephaestus.practices.version.WorkflowPin;
import de.tum.cit.aet.hephaestus.practices.version.WorkflowVersionService;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/**
 * The three steps of a change of practices: save, publish, use. Each takes several practices and changes all of them or
 * none. The page and an admin's MCP client call the same methods. Repeating a step that succeeded gives the same result.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class PracticeChanges {
    private final CatalogLock catalog;
    private final WorkspaceQueries workspaces;
    private final PracticeRepository rows;
    private final PracticeVersionRepository versionRows;
    private final PracticeService practices;
    private final PracticeVersionService versions;
    private final WorkflowVersionService packages;
    private final WorkflowDrafts workflows;
    private final PracticePublications publications;
    private final PracticeTrials trials;
    private final AuditLog audit;
    private final Removals removals;
    private final AccountReferenceService accounts;

    /** What checks a saved practice, other than the standard review. */
    public sealed interface Check {
        /** The package in the folder. Equal files are one package version, so practices that share it name the same one. */
        record Packaged(FolderWorkflow folder) implements Check {}

        /** A package that the workspace has already. */
        record Stored(WorkflowPin pin) implements Check {}
    }

    /**
     * @param expectedVersionId the current version that the draft is based on; null only for a practice that is new
     * @param check null when the standard review checks the practice
     */
    public record Draft(
            String practiceSlug,
            @Nullable Long expectedVersionId,
            CatalogPracticeDocument document,
            @Nullable Check check) {}

    public record Saved(Practice practice, PracticeVersion version) {}

    /** @param expectedVersionId the current version that the admin saw */
    public record Target(String practiceSlug, long expectedVersionId, long versionId) {}

    /** @param expectation with its reason, the answer that a changed check needs; else both are ignored */
    public record Answered(
            Target target,
            @Nullable Expectation expectation,
            @Nullable String reason) {}

    /** @param expectation the stored answer; null when the publication needed none, or the version has no publication */
    public record Published(
            Practice practice,
            PracticeVersion version,
            TestState testState,
            @Nullable Expectation expectation) {}

    /**
     * Saves each practice: a new one as a draft practice, a draft practice as its next version, and one in use as a draft
     * version beside the version in use.
     */
    @Transactional
    public List<Saved> save(WorkspaceContext ctx, List<Draft> drafts) {
        return saveAll(ctx, drafts, null);
    }

    record Compiled(long account, @Nullable WorkflowBaseDTO base, JsonNode content) {}

    private long workflow(long ws, FolderWorkflow folder, Compiled compiled) {
        var state = workflows.read(ws, compiled.account(), folder.key(), null, true);
        if (state.draft() != null && state.files().equals(folder.files()))
            return Long.parseLong(Objects.requireNonNull(state.draft()));
        var base = compiled.base();
        if (!workflows.edit(
                ws,
                compiled.account(),
                folder.key(),
                base == null ? null : base.expectedVersion(),
                base == null ? 0 : base.draftRevision(),
                base == null ? Map.of() : base.practices(),
                folder.files(),
                compiled.content()))
            throw ProblemType.PRACTICE_VERSION_CHANGED.conflict(
                    "The workflow changed. Open the draft again before you save.", null);
        return Long.parseLong(Objects.requireNonNull(workflows
                .read(ws, compiled.account(), folder.key(), null, false)
                .draft()));
    }

    @Transactional
    public List<Saved> save(WorkspaceContext ctx, List<Draft> drafts, @Nullable Compiled compiled) {
        return saveAll(ctx, drafts, compiled);
    }

    private List<Saved> saveAll(WorkspaceContext ctx, List<Draft> drafts, @Nullable Compiled compiled) {
        requireDistinct(drafts.stream().map(Draft::practiceSlug).toList());
        if (drafts.stream().anyMatch(draft -> draft.check() instanceof Check.Packaged)) catalog.acquire();
        lock(ctx);
        var pins = new HashMap<String, WorkflowPin>();
        for (var draft : drafts) {
            switch (draft.check()) {
                case null -> {}
                case Check.Stored stored -> pins.put(draft.practiceSlug(), stored.pin());
                case Check.Packaged packaged -> {
                    var folder = packaged.folder();
                    long saved = compiled == null
                            ? packages.save(ctx.id(), folder.key(), folder.files(), null)
                            : workflow(ctx.id(), folder, compiled);
                    pins.put(draft.practiceSlug(), new WorkflowPin(saved, folder.practice()));
                }
            }
        }
        var existing = new HashMap<String, Practice>();
        for (var draft : drafts)
            rows.findWithDraftsByWorkspaceIdAndSlug(ctx.id(), draft.practiceSlug())
                    .ifPresent(practice -> existing.put(draft.practiceSlug(), practice));
        lockRows(existing);
        var conflicts = new ArrayList<PracticeConflictDTO>();
        var repeated = new HashSet<String>();
        for (var draft : drafts) {
            var practice = existing.get(draft.practiceSlug());
            var expected = draft.expectedVersionId();
            if (practice == null) {
                if (expected != null) throw new EntityNotFoundException("Practice", draft.practiceSlug());
                continue;
            }
            if (!practice.getKind().equals(draft.document().kind()))
                throw new InvalidInputException("A practice keeps the kind of work that it reviews.");
            if (isSaved(practice, draft, pins.get(draft.practiceSlug()))) {
                repeated.add(draft.practiceSlug());
                continue;
            }
            if (expected == null)
                throw refused(
                        Reason.EXPECTED_VERSION_MISSING,
                        draft.practiceSlug(),
                        "This practice exists already. Name the version that this change is based on.");
            addConflict(conflicts, practice, expected);
        }
        if (!conflicts.isEmpty()) throw new StalePracticesException(conflicts);
        return drafts.stream()
                .map(draft -> {
                    var practice = existing.get(draft.practiceSlug());
                    return practice != null && repeated.contains(draft.practiceSlug())
                            ? new Saved(practice, practice.getCurrentVersion())
                            : save(ctx, practice, draft, pins.get(draft.practiceSlug()));
                })
                .toList();
    }

    private Saved save(WorkspaceContext ctx, @Nullable Practice practice, Draft draft, @Nullable WorkflowPin pin) {
        if (practice == null) {
            var created = practices.createDraft(ctx, draft.practiceSlug(), draft.document(), pin);
            return new Saved(created, created.getCurrentVersion());
        }
        if (practice.getState() == PracticeState.DRAFT)
            return new Saved(practice, practices.updateDraft(ctx, practice, draft.document(), pin));
        var proposed = versions.proposeWithWorkflow(
                practice,
                draft.document().definition(),
                pin,
                SecurityUtils.getCurrentAccountId().orElse(null));
        practices.recordUnchanged(ctx, practice);
        return new Saved(practice, proposed);
    }

    /** The current version already holds the draft. The group belongs to a draft practice only. */
    private boolean isSaved(Practice practice, Draft draft, @Nullable WorkflowPin pin) {
        if (!versions.holds(practice.getCurrentVersion(), draft.document().definition(), pin)) return false;
        var group = practice.getGroup();
        return practice.getState() != PracticeState.DRAFT
                || Objects.equals(draft.document().groupSlug(), group == null ? null : group.getSlug());
    }

    /**
     * Publishes versions. A version that is published already, or was in use before, stays as it is, and the answer says
     * what is stored.
     *
     * @param confirmNotTested the admin confirmed to publish a changed check that no trial answered
     */
    @Transactional
    public List<Published> publish(
            WorkspaceContext ctx,
            List<Answered> versionsToPublish,
            boolean confirmNotTested,
            PracticePublication.Channel channel) {
        return publish(ctx, versionsToPublish, channel, confirmNotTested, Map.of());
    }

    /** The release has already been published in the catalog. Record the workspace answer in the same transaction
     * as its first use. A mixed check has no trial and the admin must confirm it in the preview. */
    @Transactional
    public List<Practice> acceptCatalog(
            WorkspaceContext ctx, Map<Answered, TestState> selection, PracticePublication.Channel channel) {
        var changed = selection.keySet().stream()
                .filter(answer -> answer.target().versionId() != answer.target().expectedVersionId())
                .toList();
        if (!changed.isEmpty()) publish(ctx, changed, channel, true, selection);
        return putInUse(ctx, selection.keySet().stream().map(Answered::target).toList());
    }

    private List<Published> publish(
            WorkspaceContext ctx,
            List<Answered> selection,
            PracticePublication.Channel channel,
            boolean confirmNotTested,
            Map<Answered, TestState> catalog) {
        lock(ctx);
        long account = SecurityUtils.getCurrentAccountId().orElseThrow();
        // The publication names its author. The hold stays until the commit, so no erasure of the person misses it.
        if (!removals.holdForAccount(account, Removals.AccountWrite.RECORD))
            throw new AccessForbiddenException("Your account cannot publish a practice now.");
        var chosen = choose(ctx, selection.stream().map(Answered::target).toList());
        var ids = chosen.values().stream().map(Chosen::versionId).collect(Collectors.toSet());
        var published = publications.of(ctx.id(), ids);
        var unpublished = chosen.values().stream()
                .filter(choice -> !published.containsKey(choice.versionId()))
                .toList();
        requireCurrent(unpublished);
        // Comparing the checks below needs a definition that this release can read.
        unpublished.forEach(this::requireRunnable);
        Map<Long, PracticeTrials.Tried> tried = catalog.isEmpty() ? trials.tried(ctx.id(), ids) : Map.of();
        var used = versionRows.findUsed(ctx.id(), ids);
        return selection.stream()
                .map(answered -> {
                    var slug = answered.target().practiceSlug();
                    var choice = Objects.requireNonNull(chosen.get(slug));
                    var before = published.get(choice.versionId());
                    if (before != null) return published(choice, before);
                    var practice = choice.practice();
                    var trial = catalog.isEmpty()
                            ? Objects.requireNonNull(tried.get(choice.versionId()))
                                    .state()
                            : PracticeTrialState.NOT_TRIED;
                    if (!choice.isInUse() && used.contains(choice.versionId()))
                        return new Published(practice, choice.version(), Publication.testState(trial), null);
                    boolean isDraft = practice.getState() == PracticeState.DRAFT;
                    if (isDraft) requireHead(choice);
                    var compared = isDraft ? null : practice.getCurrentVersion();
                    var change = compared == null ? null : versions.change(compared, choice.version());
                    var request = new Publication.Request(
                            change, trial, confirmNotTested, answered.expectation(), answered.reason());
                    var refusal = Publication.refusal(request);
                    if (refusal != null) throw refused(slug, refusal);
                    var publication = publications.publish(
                            choice.version(),
                            compared,
                            new Publication.Outcome(
                                    change,
                                    catalog.getOrDefault(answered, Publication.testState(request)),
                                    answered.expectation(),
                                    answered.reason()),
                            channel,
                            account);
                    int number = choice.version().getNumber();
                    audit.record(ConfigAuditEntry.updated(
                            ConfigAuditEntityType.PRACTICE_DEFINITION,
                            practice.getId(),
                            ctx.id(),
                            new PracticePublicationSnapshot(number, false, null, null),
                            new PracticePublicationSnapshot(
                                    number, true, publication.getTestState(), publication.getExpectation())));
                    return published(choice, publication);
                })
                .toList();
    }

    private static Published published(Chosen choice, PracticePublication stored) {
        return new Published(choice.practice(), choice.version(), stored.getTestState(), stored.getExpectation());
    }

    /**
     * Makes each version the current one of its practice: a published version, or one that was in use before. The stored
     * version itself comes into use, with its package and its meaning. A draft practice starts in feedback mode Off.
     */
    @Transactional
    public List<Practice> use(WorkspaceContext ctx, List<Target> targets) {
        return putInUse(ctx, targets);
    }

    private List<Practice> putInUse(WorkspaceContext ctx, List<Target> targets) {
        lock(ctx);
        var chosen = choose(ctx, targets);
        var changes =
                chosen.values().stream().filter(choice -> !choice.isInUse()).toList();
        requireCurrent(changes);
        var ids = changes.stream().map(Chosen::versionId).collect(Collectors.toSet());
        var published = publications.of(ctx.id(), ids);
        var used = ids.isEmpty() ? Set.<Long>of() : versionRows.findUsed(ctx.id(), ids);
        for (var choice : changes) {
            if (choice.practice().getState() == PracticeState.DRAFT) requireHead(choice);
            requireRunnable(choice);
            if (!published.containsKey(choice.versionId()) && !used.contains(choice.versionId()))
                throw refused(Reason.NOT_PUBLISHED, choice.slug(), "Publish this version before you use it.");
        }
        requireOnePracticeForEachCheck(ctx, changes);
        for (var choice : changes) practices.putInUse(ctx, choice.practice(), choice.version());
        return targets.stream()
                .map(target -> Objects.requireNonNull(chosen.get(target.practiceSlug()))
                        .practice())
                .toList();
    }

    /** A review runs each check of a package once and gives its result to one practice. A stopped practice counts too. */
    private void requireOnePracticeForEachCheck(WorkspaceContext ctx, List<Chosen> changes) {
        var next = new HashMap<Long, PracticeVersion>();
        var slugs = new HashMap<Long, String>();
        for (var practice : rows.findByWorkspaceId(ctx.id())) {
            next.put(practice.getId(), practice.getCurrentVersion());
            slugs.put(practice.getId(), practice.getSlug());
        }
        for (var choice : changes) next.put(choice.practice().getId(), choice.version());
        for (var choice : changes) {
            var check = choice.version().getWorkflow();
            if (check == null) continue;
            next.forEach((practiceId, version) -> {
                if (!practiceId.equals(choice.practice().getId()) && check.equals(version.getWorkflow()))
                    throw refused(
                            Reason.CHECK_IN_USE,
                            choice.slug(),
                            "The practice "
                                    + slugs.getOrDefault(
                                            practiceId, version.getPractice().getSlug())
                                    + " uses the same check of this workflow package. Choose another check for one of them.");
            });
        }
    }

    private record Chosen(Practice practice, PracticeVersion version, long expectedVersionId) {
        String slug() {
            return practice.getSlug();
        }

        long versionId() {
            return Objects.requireNonNull(version.getId());
        }

        boolean isInUse() {
            return practice.getState() != PracticeState.DRAFT
                    && version.getId() != null
                    && version.getId().equals(practice.getCurrentVersion().getId());
        }
    }

    /**
     * The practices and versions that the targets name, locked. The caller holds the workspace. A version of another
     * practice is unknown here.
     */
    private Map<String, Chosen> choose(WorkspaceContext ctx, List<Target> targets) {
        requireDistinct(targets.stream().map(Target::practiceSlug).toList());
        var named = new LinkedHashMap<String, Practice>();
        for (var target : targets)
            named.put(
                    target.practiceSlug(),
                    rows.findWithDraftsByWorkspaceIdAndSlug(ctx.id(), target.practiceSlug())
                            .orElseThrow(() -> new EntityNotFoundException("Practice", target.practiceSlug())));
        lockRows(named);
        return targets.stream()
                .map(target -> {
                    var practice = Objects.requireNonNull(named.get(target.practiceSlug()));
                    var version = versionRows
                            .findByIdAndWorkspaceId(target.versionId(), ctx.id())
                            .filter(row -> row.getPractice().getId().equals(practice.getId()))
                            .orElseThrow(() ->
                                    new EntityNotFoundException("Practice version", Long.toString(target.versionId())));
                    return new Chosen(practice, version, target.expectedVersionId());
                })
                .collect(Collectors.toMap(Chosen::slug, Function.identity(), (one, same) -> one, LinkedHashMap::new));
    }

    private static void requireDistinct(List<String> slugs) {
        if (slugs.isEmpty()) throw new InvalidInputException("Choose at least one practice.");
        if (new HashSet<>(slugs).size() != slugs.size())
            throw new InvalidInputException("Name each practice only once.");
    }

    private void requireCurrent(List<Chosen> chosen) {
        var conflicts = new ArrayList<PracticeConflictDTO>();
        for (var choice : chosen) addConflict(conflicts, choice.practice(), choice.expectedVersionId());
        if (!conflicts.isEmpty()) throw new StalePracticesException(conflicts);
    }

    /** Check every version in a catalog selection, including targets that keep their current check. */
    public void requireCurrent(Map<Practice, Long> selection) {
        var conflicts = new ArrayList<PracticeConflictDTO>();
        selection.forEach((practice, expected) -> addConflict(conflicts, practice, expected));
        if (!conflicts.isEmpty()) throw new StalePracticesException(conflicts);
    }

    private void addConflict(List<PracticeConflictDTO> conflicts, Practice practice, long expectedVersionId) {
        long current = Objects.requireNonNull(practice.getCurrentVersion().getId());
        if (current == expectedVersionId) return;
        long workspaceId = practice.getCurrentVersion().getWorkspaceId();
        var author = practice.getCurrentVersion().getCreatedByAccountId();
        var by = author == null
                ? null
                : accounts.references(workspaceId, List.of(author)).get(author);
        var changed = versionRows
                .findByIdAndWorkspaceId(expectedVersionId, workspaceId)
                .filter(seen -> seen.getPractice().getId().equals(practice.getId()))
                .map(seen -> versions.differences(seen, practice.getCurrentVersion()))
                .orElse(List.of());
        conflicts.add(new PracticeConflictDTO(
                practice.getSlug(), Long.toString(expectedVersionId), Long.toString(current), by, changed));
    }

    private void requireRunnable(Chosen choice) {
        if (!versions.canRun(choice.practice().getKind(), choice.version()))
            throw refused(Reason.CANNOT_RUN, choice.slug(), PracticeVersionStatuses.whyItCannotRun(choice.version()));
    }

    /** The current version of a draft practice is its newest one. */
    private static void requireHead(Chosen choice) {
        if (choice.versionId()
                != Objects.requireNonNull(choice.practice().getCurrentVersion().getId()))
            throw refused(
                    Reason.NOT_THE_NEWEST_DRAFT, choice.slug(), "Choose the newest version of this draft practice.");
    }

    private static PracticeChangeRefusedException refused(Reason reason, String slug, String message) {
        return new PracticeChangeRefusedException(reason, slug, message);
    }

    private static PracticeChangeRefusedException refused(String slug, Publication.Refusal refusal) {
        return switch (refusal) {
            case NOTHING_CHANGED ->
                refused(Reason.NOTHING_CHANGED, slug, "This version is the same as the version in use.");
            case EXPECTATION_MISSING ->
                refused(
                        Reason.EXPECTATION_MISSING,
                        slug,
                        "Say if the practice still expects the same. The check changed.");
            case REASON_MISSING -> refused(Reason.REASON_MISSING, slug, "Write a reason for your answer.");
            case REASON_INVALID ->
                refused(
                        Reason.REASON_INVALID,
                        slug,
                        "Write the reason in at most 1,000 characters, without control characters.");
            case NOT_TESTED ->
                refused(
                        Reason.NOT_TESTED,
                        slug,
                        "No test of this check gave an answer. Test it, or confirm that you want to publish it without a test.");
        };
    }

    private void lock(WorkspaceContext ctx) {
        if (workspaces.findByIdForUpdate(ctx.id()).isEmpty())
            throw new EntityNotFoundException("Workspace", ctx.slug());
    }

    private void lockRows(Map<String, Practice> named) {
        named.values().stream()
                .map(Practice::getId)
                .sorted(Comparator.naturalOrder())
                .forEach(rows::findWithDraftsByIdForUpdate);
    }
}
