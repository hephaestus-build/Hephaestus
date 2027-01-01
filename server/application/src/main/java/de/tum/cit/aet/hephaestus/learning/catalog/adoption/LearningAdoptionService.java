package de.tum.cit.aet.hephaestus.learning.catalog.adoption;

import de.tum.cit.aet.hephaestus.learning.catalog.LearningCatalog;
import de.tum.cit.aet.hephaestus.learning.catalog.adoption.dto.CatalogItemDTO;
import de.tum.cit.aet.hephaestus.learning.catalog.adoption.dto.CatalogRefDTO;
import de.tum.cit.aet.hephaestus.learning.catalog.adoption.dto.LearningReleaseDTO;
import de.tum.cit.aet.hephaestus.learning.catalog.adoption.dto.LearningReleaseDecisionDTO;
import de.tum.cit.aet.hephaestus.learning.catalog.adoption.dto.OfferedLearningDTO;
import de.tum.cit.aet.hephaestus.learning.catalog.adoption.dto.ShownPictureDTO;
import de.tum.cit.aet.hephaestus.learning.catalog.adoption.dto.ShownTextDTO;
import de.tum.cit.aet.hephaestus.learning.material.LearningEntryRepository;
import de.tum.cit.aet.hephaestus.learning.material.LearningEntryRepository.Entry;
import de.tum.cit.aet.hephaestus.learning.material.LearningEntryRepository.Version;
import de.tum.cit.aet.hephaestus.learning.material.LearningEntryService;
import de.tum.cit.aet.hephaestus.learning.material.OfferedTexts;
import de.tum.cit.aet.hephaestus.learning.material.contract.LearningKind;
import de.tum.cit.aet.hephaestus.learning.material.contract.LearningState;
import de.tum.cit.aet.hephaestus.learning.material.dto.LearningContentDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceCreatedEvent;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.ProblemType;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import tools.jackson.databind.json.JsonMapper;

/**
 * Copies entries of the catalog into a workspace. The copy belongs to the workspace: a newer text in the catalog waits
 * until an admin takes or declines it, and links between entries never change with it.
 */
@Service
@OwnerScope.StoredOwnerOperation
@ConditionalOnServerRole
@RequiredArgsConstructor
public class LearningAdoptionService {
    private final LearningCatalog catalog;
    private final LearningEntryRepository entries;
    private final LearningEntryService changes;
    private final WorkspaceQueries workspaces;
    private final OwnerScope owners;
    private final AuditLog audit;
    private final JsonMapper json;

    @Transactional(readOnly = true)
    public List<CatalogItemDTO> offered(WorkspaceContext ctx) {
        owners.ofWorkspaceJob(ctx.id());
        var here = here(ctx);
        var offered = catalog.offered();
        return offered.values().stream()
                .map(entry -> {
                    var ref = ref(entry, here.get(entry.key()));
                    var content = entry.content();
                    return new CatalogItemDTO(
                            ref.key(),
                            ref.kind(),
                            ref.name(),
                            ref.taken(),
                            ref.keyInUse(),
                            content.text().summary(),
                            content.icon(),
                            content.color(),
                            material(entry, offered, here));
                })
                .toList();
    }

    /** The whole text of an entry that the workspace can take, because people read it as soon as it is taken. */
    @Transactional(readOnly = true)
    public OfferedLearningDTO offered(WorkspaceContext ctx, String key) {
        owners.ofWorkspaceJob(ctx.id());
        var offered = catalog.offered();
        var entry = offered.get(key);
        if (entry == null) throw new EntityNotFoundException("Catalog entry", key);
        var here = here(ctx);
        var ref = ref(entry, here.get(key));
        var content = entry.content();
        return new OfferedLearningDTO(
                key,
                ref.kind(),
                ref.taken(),
                ref.keyInUse(),
                content.icon(),
                content.color(),
                shown(content.text()),
                tag(entry, offered),
                material(entry, offered, here));
    }

    private static List<CatalogRefDTO> material(
            LearningCatalog.Entry of, Map<String, LearningCatalog.Entry> offered, Map<String, Entry> here) {
        return of.content().material().stream()
                .map(offered::get)
                .filter(Objects::nonNull)
                .map(material -> ref(material, here.get(material.key())))
                .toList();
    }

    private static ShownTextDTO shown(LearningContentDTO text) {
        return new ShownTextDTO(
                text.name(),
                text.summary(),
                text.page(),
                text.pictures().stream()
                        .map(picture -> new ShownPictureDTO(
                                picture.fileName(), picture.svg(), CanonicalDigest.sha256Hex(picture.svg())))
                        .toList());
    }

    private static CatalogRefDTO ref(LearningCatalog.Entry entry, @Nullable Entry here) {
        boolean taken = isTaken(entry, here);
        return new CatalogRefDTO(
                entry.key(), entry.kind(), entry.content().text().name(), taken, here != null && !taken);
    }

    /** An own entry with the key of the catalog is about something else, and so is one of another kind. */
    private static boolean isTaken(LearningCatalog.Entry entry, @Nullable Entry here) {
        return here != null && here.catalogKey() != null && here.kind() == entry.kind();
    }

    /**
     * Takes an entry. A competency brings its material that the workspace does not have yet.
     *
     * @param offeredTag the texts that the admin read, because people read them as soon as the entry is taken
     */
    @Transactional
    public void take(WorkspaceContext ctx, String key, String offeredTag) {
        changes.lock(ctx);
        var offered = catalog.offered();
        var wanted = offered.get(key);
        if (wanted == null) throw new EntityNotFoundException("Catalog entry", key);
        var here = entries.find(ctx.id(), key).orElse(null);
        if (isTaken(wanted, here)) return;
        if (here != null)
            throw ProblemType.LEARNING_KEY_IN_USE.conflict(
                    "This workspace has an entry of its own with the key " + key
                            + ". Delete it before you take the entry of the catalog.",
                    null);
        if (!tag(wanted, offered).equals(offeredTag))
            throw ProblemType.CHANGED_SINCE_SHOWN.conflict(
                    "The text of the catalog changed after you opened it. Read it again.", null);
        for (var added : copy(ctx.id(), wanted, offered))
            audit.record(ConfigAuditEntry.created(
                    ConfigAuditEntityType.LEARNING_ENTRY, added, ctx.id(), entries.snapshot(ctx.id(), added)));
    }

    /** Copies the entry with its links, and answers the ids of all new entries. */
    private List<Long> copy(long workspace, LearningCatalog.Entry wanted, Map<String, LearningCatalog.Entry> offered) {
        var added = new ArrayList<Long>();
        added.add(add(workspace, wanted));
        if (wanted.kind() != LearningKind.COMPETENCY) {
            var competencies = offered.values().stream()
                    .filter(entry -> entry.content().material().contains(wanted.key()))
                    .filter(entry ->
                            isTaken(entry, entries.find(workspace, entry.key()).orElse(null)))
                    .map(LearningCatalog.Entry::key)
                    .toList();
            entries.explain(workspace, require(workspace, wanted.key()), competencies);
            return added;
        }
        for (var key : wanted.content().material()) {
            var material = offered.get(key);
            if (material == null) continue;
            if (entries.find(workspace, key).isEmpty()) added.add(add(workspace, material));
            var here = require(workspace, key);
            if (isTaken(material, here)) entries.explain(workspace, here, Set.of(wanted.key()));
        }
        return added;
    }

    private long add(long workspace, LearningCatalog.Entry entry) {
        var content = entry.content();
        long id = entries.add(workspace, entry.key(), entry.kind(), content.icon(), content.color());
        long version = entries.addFromCatalog(workspace, id, content.text());
        entries.use(workspace, id, version);
        entries.decided(workspace, id, entry.key(), version);
        return id;
    }

    /** Runs before the commit that creates the workspace, so no workspace exists without its entries. */
    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    @Transactional(propagation = Propagation.MANDATORY)
    public void onWorkspaceCreated(WorkspaceCreatedEvent event) {
        long workspace = event.workspaceId();
        if (workspaces.findByIdForUpdate(workspace).isEmpty())
            throw new EntityNotFoundException("Workspace", workspace);
        owners.ofWorkspaceJob(workspace);
        if (!entries.installing(workspace)) return;
        var offered = catalog.offered();
        for (var entry : offered.values())
            if (entries.find(workspace, entry.key()).isEmpty()) copy(workspace, entry, offered);
    }

    private record Waiting(Entry entry, Version current, LearningContentDTO base, LearningContentDTO offered) {}

    @Transactional(readOnly = true)
    public List<LearningReleaseDTO> releases(WorkspaceContext ctx) {
        owners.ofWorkspaceJob(ctx.id());
        var offered = catalog.words();
        var here = entries.all(ctx.id()).stream()
                .filter(entry -> entry.state() != LearningState.ARCHIVED)
                .toList();
        var versions = versions(ctx, here);
        var drafts = entries.withDraft(ctx.id());
        return here.stream()
                .map(entry -> waiting(entry, offered, versions))
                .filter(Objects::nonNull)
                .map(waiting -> new LearningReleaseDTO(
                        waiting.entry().key(),
                        waiting.entry().kind(),
                        shown(waiting.current().content()),
                        shown(waiting.base()),
                        shown(waiting.offered()),
                        !Objects.equals(
                                waiting.entry().currentVersionId(),
                                waiting.entry().catalogVersionId()),
                        drafts.contains(waiting.entry().id()),
                        waiting.current().number(),
                        tag(waiting.offered())))
                .toList();
    }

    /** The words in use and the words of the last decision of entries that came from the catalog. */
    private Map<Long, Version> versions(WorkspaceContext ctx, List<Entry> of) {
        var ids = new HashSet<Long>();
        for (var entry : of) {
            var decided = entry.catalogVersionId();
            var used = entry.currentVersionId();
            if (decided == null || used == null) continue;
            ids.add(decided);
            ids.add(used);
        }
        return entries.versions(ctx.id(), ids);
    }

    private static @Nullable Waiting waiting(
            Entry entry, Map<OfferedTexts.Ref, LearningContentDTO> offered, Map<Long, Version> versions) {
        var decided = entry.catalogVersionId();
        var used = entry.currentVersionId();
        if (decided == null || used == null) return null;
        var words = OfferedTexts.of(entry, offered);
        var base = Objects.requireNonNull(versions.get(decided)).content();
        if (words == null || !OfferedTexts.changed(words, base)) return null;
        return new Waiting(entry, Objects.requireNonNull(versions.get(used)), base, words);
    }

    /** Puts the words of the catalog in use. The earlier words stay as a version, and a draft stays as it is. */
    @Transactional
    public void takeRelease(WorkspaceContext ctx, String key, LearningReleaseDecisionDTO decision) {
        decide(ctx, key, decision, true);
    }

    /** Keeps the words in use. The catalog asks again when it has other words. */
    @Transactional
    public void keepOwn(WorkspaceContext ctx, String key, LearningReleaseDecisionDTO decision) {
        decide(ctx, key, decision, false);
    }

    private void decide(WorkspaceContext ctx, String key, LearningReleaseDecisionDTO decision, boolean take) {
        changes.change(ctx, key, entry -> {
            var versions = versions(ctx, List.of(entry));
            var waiting = waiting(entry, catalog.words(), versions);
            if (waiting == null) {
                // A client that lost the answer sends the same decision again.
                var decided = entry.catalogVersionId() == null ? null : versions.get(entry.catalogVersionId());
                boolean taken = Objects.equals(entry.currentVersionId(), entry.catalogVersionId());
                if (decided != null && taken == take && tag(decided.content()).equals(decision.offeredTag())) return;
                throw changed();
            }
            if (waiting.current().number() != decision.currentVersion()
                    || !tag(waiting.offered()).equals(decision.offeredTag())) throw changed();
            long version = entries.addFromCatalog(ctx.id(), entry.id(), waiting.offered());
            if (take) entries.use(ctx.id(), entry.id(), version);
            entries.decided(ctx.id(), entry.id(), Objects.requireNonNull(entry.catalogKey()), version);
        });
    }

    private static RuntimeException changed() {
        return ProblemType.CHANGED_SINCE_SHOWN.conflict(
                "Your text or the text of the catalog changed after you opened them. Compare them again.", null);
    }

    private String tag(LearningContentDTO words) {
        return CanonicalDigest.sha256Hex(json.writeValueAsString(words));
    }

    /** What people get to read when a workspace takes the entry. */
    private String tag(LearningCatalog.Entry entry, Map<String, LearningCatalog.Entry> offered) {
        var material = entry.content().material().stream()
                .map(offered::get)
                .filter(Objects::nonNull)
                .map(LearningCatalog.Entry::content)
                .toList();
        return CanonicalDigest.sha256Hex(json.writeValueAsString(List.of(entry.content(), material)));
    }

    private Map<String, Entry> here(WorkspaceContext ctx) {
        return entries.all(ctx.id()).stream().collect(Collectors.toMap(Entry::key, Function.identity()));
    }

    private Entry require(long workspace, String key) {
        return entries.find(workspace, key).orElseThrow();
    }
}
