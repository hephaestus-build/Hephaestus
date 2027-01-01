package de.tum.cit.aet.hephaestus.learning.material;

import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.account.auth.AccountReferenceService;
import de.tum.cit.aet.hephaestus.accounts.account.dto.AccountRefDTO;
import de.tum.cit.aet.hephaestus.learning.material.LearningEntryRepository.Entry;
import de.tum.cit.aet.hephaestus.learning.material.LearningEntryRepository.PublishedVersion;
import de.tum.cit.aet.hephaestus.learning.material.LearningEntryRepository.Version;
import de.tum.cit.aet.hephaestus.learning.material.contract.LearningKind;
import de.tum.cit.aet.hephaestus.learning.material.contract.LearningState;
import de.tum.cit.aet.hephaestus.learning.material.dto.CreateLearningEntryRequestDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.LearningContentDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.LearningDraftDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.LearningVersionDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.LearningVersionTextDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.web.errors.ProblemType;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Writes the entries of Learning. An admin edits a draft, and people see its words only after a publication. */
@Service
@OwnerScope.StoredOwnerOperation
@ConditionalOnServerRole
@RequiredArgsConstructor
public class LearningEntryService {
    private final LearningEntryRepository entries;
    private final WorkspaceQueries workspaces;
    private final OwnerScope owners;
    private final AccountReferenceService accounts;
    private final AuditLog audit;

    @Transactional
    public void create(WorkspaceContext ctx, CreateLearningEntryRequestDTO request) {
        lock(ctx);
        LearningTextRules.checkDraft(request.content());
        boolean competency = request.kind() == LearningKind.COMPETENCY;
        if (competency && !request.competencies().isEmpty())
            throw new InvalidInputException("A competency does not explain another competency.");
        if (!competency && (request.icon() != null || request.color() != null))
            throw new InvalidInputException("Only a competency has an icon and a color.");
        if (entries.find(ctx.id(), request.key()).isPresent())
            throw ProblemType.LEARNING_KEY_IN_USE.conflict(
                    "This workspace already has an entry with the key " + request.key() + ". Choose another key.",
                    null);
        long id = entries.add(ctx.id(), request.key(), request.kind(), request.icon(), request.color());
        entries.addDraft(ctx.id(), id, request.content(), self());
        explain(ctx, require(ctx, request.key()), Set.copyOf(request.competencies()));
        audit.record(ConfigAuditEntry.created(
                ConfigAuditEntityType.LEARNING_ENTRY, id, ctx.id(), entries.snapshot(ctx.id(), id)));
    }

    @Transactional(readOnly = true)
    public LearningDraftDTO draft(WorkspaceContext ctx, String key) {
        owners.ofWorkspaceJob(ctx.id());
        return view(
                ctx,
                entries.draft(ctx.id(), require(ctx, key).id())
                        .orElseThrow(() -> new EntityNotFoundException("Draft", key)));
    }

    /**
     * Saves the draft, or starts one.
     *
     * @param expectedRevision the draft that the admin edited, or null if there was none
     * @param currentVersion the version in use that a new draft starts from. It does not count for a draft that exists:
     *     the admin may publish that draft after other words came into use
     */
    @Transactional
    public LearningDraftDTO saveDraft(
            WorkspaceContext ctx,
            String key,
            @Nullable Integer expectedRevision,
            @Nullable Integer currentVersion,
            LearningContentDTO content) {
        LearningTextRules.checkDraft(content);
        var entry = lock(ctx, key);
        var draft = entries.draft(ctx.id(), entry.id()).orElse(null);
        // A client that lost the answer sends the same save again.
        if (draft != null && draft.content().equals(content)) return view(ctx, draft);
        if (expectedRevision == null) {
            if (draft != null) throw stale(ctx, draft);
            requireInUse(entry, currentVersion);
            entries.addDraft(ctx.id(), entry.id(), content, self());
        } else {
            entries.saveDraft(ctx.id(), expected(ctx, draft, expectedRevision).id(), content, self());
        }
        return view(ctx, entries.draft(ctx.id(), entry.id()).orElseThrow());
    }

    /** Throws the draft away. The words in use stay. */
    @Transactional
    public void discardDraft(WorkspaceContext ctx, String key, int expectedRevision) {
        var entry = lock(ctx, key);
        var draft = entries.draft(ctx.id(), entry.id()).orElse(null);
        if (draft == null) return;
        expected(ctx, draft, expectedRevision);
        if (entry.state() == LearningState.DRAFT)
            throw new InvalidInputException("This entry has no other version. Delete the entry instead.");
        entries.deleteDraft(ctx.id(), draft.id());
    }

    @Transactional
    public void publish(WorkspaceContext ctx, String key, int expectedRevision) {
        change(ctx, key, entry -> {
            var draft = expected(ctx, entries.draft(ctx.id(), entry.id()).orElse(null), expectedRevision);
            LearningTextRules.checkPublished(entry.kind(), draft.content());
            entries.publish(ctx.id(), draft.id());
            entries.use(ctx.id(), entry.id(), draft.id());
        });
    }

    @Transactional(readOnly = true)
    public List<LearningVersionDTO> versions(WorkspaceContext ctx, String key) {
        owners.ofWorkspaceJob(ctx.id());
        var entry = require(ctx, key);
        var versions = entries.published(ctx.id(), entry.id());
        var people = people(
                ctx,
                versions.stream()
                        .map(PublishedVersion::createdBy)
                        .filter(Objects::nonNull)
                        .collect(Collectors.toSet()));
        return versions.stream()
                .map(version -> {
                    var by = version.createdBy();
                    return new LearningVersionDTO(
                            version.number(),
                            version.name(),
                            version.summary(),
                            version.publishedAt(),
                            by == null ? null : people.get(by),
                            Objects.equals(version.id(), entry.currentVersionId()),
                            version.fromCatalog(),
                            version.sourceCommit());
                })
                .toList();
    }

    @Transactional(readOnly = true)
    public LearningVersionTextDTO version(WorkspaceContext ctx, String key, int number) {
        owners.ofWorkspaceJob(ctx.id());
        var content = published(ctx, require(ctx, key), number).content();
        return new LearningVersionTextDTO(
                number, content.name(), content.summary(), content.page(), content.pictures());
    }

    private Version published(WorkspaceContext ctx, Entry entry, int number) {
        return entries.published(ctx.id(), entry.id(), number)
                .orElseThrow(() -> new EntityNotFoundException("Version", String.valueOf(number)));
    }

    /**
     * Puts a published version in use, an older or a newer one.
     *
     * @param currentVersion the version that was in use when the admin chose
     */
    @Transactional
    public void use(WorkspaceContext ctx, String key, int number, int currentVersion) {
        change(ctx, key, entry -> {
            // A client that lost the answer sends the same choice again.
            if (Objects.equals(entry.currentVersion(), number)) return;
            var chosen = published(ctx, entry, number);
            requireInUse(entry, currentVersion);
            entries.use(ctx.id(), entry.id(), chosen.id());
        });
    }

    private static void requireInUse(Entry entry, @Nullable Integer currentVersion) {
        if (!Objects.equals(entry.currentVersion(), currentVersion)) throw changed();
    }

    private static RuntimeException changed() {
        return ProblemType.CHANGED_SINCE_SHOWN.conflict("Somebody changed this entry after you opened it.", null);
    }

    /** Archives an entry or brings it back. */
    @Transactional
    public void setState(WorkspaceContext ctx, String key, LearningState state) {
        change(ctx, key, entry -> {
            if (state == LearningState.DRAFT)
                throw new InvalidInputException("A published entry does not become a draft again. Archive it.");
            if (entry.state() == LearningState.DRAFT)
                throw new InvalidInputException("Publish the draft first, or delete the entry.");
            entries.setState(ctx.id(), entry.id(), state);
        });
    }

    /**
     * Deletes an entry that nothing names. Nothing brings it back, so it goes only as the admin saw it.
     *
     * @param currentVersion the version in use, or null for an entry that nobody published
     * @param draftRevision the draft, or null if there was none
     */
    @Transactional
    public void delete(
            WorkspaceContext ctx, String key, @Nullable Integer currentVersion, @Nullable Integer draftRevision) {
        var entry = lock(ctx, key);
        requireInUse(entry, currentVersion);
        var draft = entries.draft(ctx.id(), entry.id()).map(Version::revision).orElse(null);
        if (!Objects.equals(draft, draftRevision)) throw changed();
        var before = entries.snapshot(ctx.id(), entry.id());
        try {
            entries.delete(ctx.id(), entry.id());
        } catch (DataIntegrityViolationException named) {
            throw ProblemType.LEARNING_ENTRY_IN_USE.conflict(
                    "A criterion, a Check or a Finding names this entry. Archive it instead.", named);
        }
        audit.record(ConfigAuditEntry.deleted(ConfigAuditEntityType.LEARNING_ENTRY, entry.id(), ctx.id(), before));
    }

    /** Says which competencies a material explains. It comes last in each new one. */
    @Transactional
    public void setCompetencies(WorkspaceContext ctx, String key, List<String> from, List<String> to) {
        change(ctx, key, material -> {
            if (material.kind() == LearningKind.COMPETENCY) throw new EntityNotFoundException("Practice", key);
            var now = new HashSet<>(entries.competenciesOf(ctx.id(), material.id()));
            var wanted = new HashSet<>(to);
            if (now.equals(wanted)) return;
            requireSame(now, new HashSet<>(from));
            var gone = new HashSet<>(now);
            gone.removeAll(wanted);
            entries.explainNoMore(ctx.id(), material.id(), gone);
            wanted.removeAll(now);
            explain(ctx, material, wanted);
        });
    }

    private void explain(WorkspaceContext ctx, Entry material, Set<String> competencies) {
        if (entries.explain(ctx.id(), material, competencies) != competencies.size())
            throw new InvalidInputException("One of the competencies does not exist. Load the list again.");
    }

    /** What an admin saw is still true, or the change is refused. */
    public static void requireSame(Object now, Object seen) {
        if (!now.equals(seen))
            throw ProblemType.CHANGED_SINCE_SHOWN.conflict("Somebody changed this list after you opened it.", null);
    }

    /** One change of a published fact of an entry. */
    @FunctionalInterface
    public interface Change {
        void apply(Entry entry);
    }

    /** Runs one change under the lock of the workspace and records it in the audit. */
    @Transactional(propagation = Propagation.REQUIRED)
    public void change(WorkspaceContext ctx, String key, Change change) {
        var entry = lock(ctx, key);
        var before = entries.snapshot(ctx.id(), entry.id());
        change.apply(entry);
        audit.record(ConfigAuditEntry.updated(
                ConfigAuditEntityType.LEARNING_ENTRY,
                entry.id(),
                ctx.id(),
                before,
                entries.snapshot(ctx.id(), entry.id())));
    }

    private Entry lock(WorkspaceContext ctx, String key) {
        lock(ctx);
        return require(ctx, key);
    }

    /** Binds the workspace and holds its lock: no second admin changes its entries until this transaction ends. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lock(WorkspaceContext ctx) {
        owners.ofWorkspaceJob(ctx.id());
        if (workspaces.findByIdForUpdate(ctx.id()).isEmpty())
            throw new EntityNotFoundException("Workspace", ctx.slug());
    }

    private Entry require(WorkspaceContext ctx, String key) {
        return entries.find(ctx.id(), key)
                .orElseThrow(() -> new EntityNotFoundException("Competency or practice", key));
    }

    private Version expected(WorkspaceContext ctx, @Nullable Version draft, int revision) {
        if (draft == null) throw new StaleDraftException(StaleDraftException.Reason.GONE, null, null);
        if (draft.revision() != revision) throw stale(ctx, draft);
        return draft;
    }

    private StaleDraftException stale(WorkspaceContext ctx, Version draft) {
        return new StaleDraftException(
                StaleDraftException.Reason.CHANGED, person(ctx, draft.updatedBy()), draft.updatedAt());
    }

    private LearningDraftDTO view(WorkspaceContext ctx, Version draft) {
        var content = draft.content();
        return new LearningDraftDTO(
                draft.revision(),
                draft.updatedAt(),
                person(ctx, draft.updatedBy()),
                content.name(),
                content.summary(),
                content.page(),
                content.pictures());
    }

    private @Nullable AccountRefDTO person(WorkspaceContext ctx, @Nullable Long account) {
        return account == null ? null : people(ctx, Set.of(account)).get(account);
    }

    private Map<Long, AccountRefDTO> people(WorkspaceContext ctx, Set<Long> ids) {
        return accounts.references(ctx.id(), ids);
    }

    private static long self() {
        return SecurityUtils.getCurrentAccountId().orElseThrow();
    }
}
