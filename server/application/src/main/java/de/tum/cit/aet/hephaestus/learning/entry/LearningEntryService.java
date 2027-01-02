package de.tum.cit.aet.hephaestus.learning.entry;

import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.identities.auth.AccountReferenceService;
import de.tum.cit.aet.hephaestus.accounts.identities.dto.AccountRefDTO;
import de.tum.cit.aet.hephaestus.learning.LearningState;
import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.learning.entry.LearningEntryRepository.Entry;
import de.tum.cit.aet.hephaestus.learning.entry.LearningEntryRepository.PublishedVersion;
import de.tum.cit.aet.hephaestus.learning.entry.LearningEntryRepository.Version;
import de.tum.cit.aet.hephaestus.learning.entry.dto.CreateLearningEntryRequestDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LearningDraftDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LearningVersionDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LearningVersionTextDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.SaveLearningDraftRequestDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.web.errors.ProblemType;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** Writes the entries of Learning. An admin edits a draft, and people see its words only after a publication. */
@Service
@OwnerScope.StoredOwnerOperation
@ConditionalOnServerRole
@RequiredArgsConstructor
public class LearningEntryService {
    private final LearningEntryRepository entries;
    private final LearningChanges changes;
    private final LearningLinkService links;
    private final LearningPlaces places;
    private final TransactionTemplate transactions;
    private final OwnerScope owners;
    private final AccountReferenceService accounts;
    private final AuditLog audit;

    /** Starts an entry as a draft. An admin can ask the tool of a place, so nothing holds a transaction before. */
    public void create(WorkspaceContext ctx, CreateLearningEntryRequestDTO request) {
        LearningTextRules.checkDraft(request.type(), request.content());
        if (request.type() != LearningType.COMPETENCY && (request.icon() != null || request.color() != null))
            throw new InvalidInputException("Only a competency has an icon and a color.");
        places.requireOpen(ctx, request.content());
        transactions.executeWithoutResult(_ -> {
            changes.lock(ctx);
            if (entries.find(ctx.id(), request.key()).isPresent())
                throw ProblemType.LEARNING_KEY_IN_USE.conflict(
                        "This workspace already has an entry with the key " + request.key() + ". Choose another key.",
                        null);
            long id = entries.add(ctx.id(), request.key(), request.type(), request.icon(), request.color());
            entries.addDraft(ctx.id(), id, request.content(), self());
            links.add(ctx, require(ctx, request.key()), Set.copyOf(request.helpsWith()));
            audit.record(ConfigAuditEntry.created(
                    ConfigAuditEntityType.LEARNING_ENTRY, id, ctx.id(), entries.snapshot(ctx.id(), id)));
        });
    }

    private record SavedDraft(Version draft, @Nullable AccountRefDTO updatedBy) {}

    /** The draft as this admin may read it. It can ask the tool of its place, so nothing holds a transaction before. */
    public LearningDraftDTO draft(WorkspaceContext ctx, String key) {
        return shown(ctx, () -> {
            owners.ofWorkspaceJob(ctx.id());
            return entries.draft(ctx.id(), require(ctx, key).id())
                    .orElseThrow(() -> new EntityNotFoundException("Draft", key));
        });
    }

    /** Saves the draft, or starts one. An admin can ask the tool of a place, so nothing holds a transaction before. */
    public LearningDraftDTO saveDraft(WorkspaceContext ctx, String key, SaveLearningDraftRequestDTO request) {
        if (request.placeHidden() && request.content().place() != null)
            throw new InvalidInputException("Send a new place, or placeHidden to keep the stored one. Not both.");
        places.requireOpen(ctx, request.content());
        return shown(ctx, () -> store(ctx, key, request));
    }

    private Version store(WorkspaceContext ctx, String key, SaveLearningDraftRequestDTO request) {
        var entry = lock(ctx, key);
        var draft = entries.draft(ctx.id(), entry.id()).orElse(null);
        var content = request.content();
        if (request.placeHidden()) {
            var from = draft == null ? inUse(ctx, entry) : draft;
            content = content.at(from == null ? null : from.content().place());
        }
        LearningTextRules.checkDraft(entry.type(), content);
        // A client that lost the answer sends the same save again.
        if (draft != null && draft.content().equals(content)) return draft;
        var expectedRevision = request.expectedRevision();
        if (expectedRevision == null) {
            // The admin may publish a draft that exists after other words came into use, so only a new one names them.
            if (draft != null) throw stale(ctx, draft);
            requireInUse(entry, request.currentVersion());
            entries.addDraft(ctx.id(), entry.id(), content, self());
        } else {
            entries.saveDraft(ctx.id(), expected(ctx, draft, expectedRevision).id(), content, self());
        }
        return entries.draft(ctx.id(), entry.id()).orElseThrow();
    }

    private @Nullable Version inUse(WorkspaceContext ctx, Entry entry) {
        var current = entry.currentVersionId();
        return current == null
                ? null
                : entries.versions(ctx.id(), Set.of(current)).get(current);
    }

    private LearningDraftDTO shown(WorkspaceContext ctx, Supplier<Version> stored) {
        var saved = Objects.requireNonNull(transactions.execute(_ -> {
            var draft = stored.get();
            return new SavedDraft(draft, person(ctx, draft.updatedBy()));
        }));
        var draft = saved.draft();
        return LearningDraftDTO.of(
                draft.revision(),
                draft.updatedAt(),
                saved.updatedBy(),
                draft.content(),
                places.hides(ctx, draft.content().place()));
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
        changes.change(ctx, key, entry -> {
            var draft = expected(ctx, entries.draft(ctx.id(), entry.id()).orElse(null), expectedRevision);
            LearningTextRules.checkPublished(entry.type(), draft.content());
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
                            version.fromCatalog());
                })
                .toList();
    }

    /** The words of a published version as this admin may read them. It can ask the tool of its place. */
    public LearningVersionTextDTO version(WorkspaceContext ctx, String key, int number) {
        var version = Objects.requireNonNull(transactions.execute(_ -> {
            owners.ofWorkspaceJob(ctx.id());
            return published(ctx, require(ctx, key), number);
        }));
        return LearningVersionTextDTO.of(
                number, version.content(), places.hides(ctx, version.content().place()));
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
        changes.change(ctx, key, entry -> {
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
        changes.change(ctx, key, entry -> {
            if (state == LearningState.DRAFT)
                throw new InvalidInputException("A published entry does not become a draft again. Archive it.");
            if (entry.state() == LearningState.DRAFT)
                throw new InvalidInputException("Publish the draft first, or delete the entry.");
            entries.setState(ctx.id(), entry.id(), state);
        });
    }

    /**
     * Deletes an entry that nobody published. Nothing brings it back, so it goes only as the admin saw it. A published
     * entry stays, because goals, criteria, Checks and Findings name it.
     */
    @Transactional
    public void delete(WorkspaceContext ctx, String key, int expectedRevision) {
        var entry = lock(ctx, key);
        if (entry.state() != LearningState.DRAFT)
            throw ProblemType.LEARNING_ENTRY_IN_USE.conflict(
                    "People already read this entry, so it stays. Archive it instead.", null);
        var draft = entries.draft(ctx.id(), entry.id()).map(Version::revision).orElse(null);
        if (!Objects.equals(draft, expectedRevision)) throw changed();
        var before = entries.snapshot(ctx.id(), entry.id());
        entries.delete(ctx.id(), entry.id());
        audit.record(ConfigAuditEntry.deleted(ConfigAuditEntityType.LEARNING_ENTRY, entry.id(), ctx.id(), before));
    }

    private Entry lock(WorkspaceContext ctx, String key) {
        changes.lock(ctx);
        return require(ctx, key);
    }

    private Entry require(WorkspaceContext ctx, String key) {
        return entries.find(ctx.id(), key).orElseThrow(() -> new EntityNotFoundException("Entry", key));
    }

    private Version expected(WorkspaceContext ctx, @Nullable Version draft, int read) {
        if (draft == null) throw new StaleDraftException(StaleDraftException.Reason.GONE, null, null);
        if (draft.revision() != read) throw stale(ctx, draft);
        return draft;
    }

    private StaleDraftException stale(WorkspaceContext ctx, Version draft) {
        return new StaleDraftException(
                StaleDraftException.Reason.CHANGED, person(ctx, draft.updatedBy()), draft.updatedAt());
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
