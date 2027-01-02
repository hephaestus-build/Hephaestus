package de.tum.cit.aet.hephaestus.learning.entry.catalog;

import de.tum.cit.aet.hephaestus.learning.LearningState;
import de.tum.cit.aet.hephaestus.learning.entry.LearningChanges;
import de.tum.cit.aet.hephaestus.learning.entry.LearningEntryRepository;
import de.tum.cit.aet.hephaestus.learning.entry.LearningEntryRepository.Entry;
import de.tum.cit.aet.hephaestus.learning.entry.LearningEntryRepository.Shipped;
import de.tum.cit.aet.hephaestus.learning.entry.LearningEntryRepository.Version;
import de.tum.cit.aet.hephaestus.learning.entry.LearningLinkRepository;
import de.tum.cit.aet.hephaestus.learning.entry.LearningLinkRepository.Help;
import de.tum.cit.aet.hephaestus.learning.entry.LearningPlaces;
import de.tum.cit.aet.hephaestus.learning.entry.OfferedTexts;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.dto.CatalogItemDTO;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.dto.CatalogRefDTO;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.dto.LearningReleaseDTO;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.dto.LearningReleaseDecisionDTO;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.dto.OfferedLearningDTO;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.dto.ShownPictureDTO;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.dto.ShownTextDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LearningContentDTO;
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
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;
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
    private final LearningLinkRepository links;
    private final LearningChanges changes;
    private final WorkspaceQueries workspaces;
    private final OwnerScope owners;
    private final LearningPlaces places;
    private final TransactionTemplate transactions;
    private final AuditLog audit;
    private final JsonMapper json;

    @Transactional(readOnly = true)
    public List<CatalogItemDTO> offered(WorkspaceContext ctx) {
        owners.ofWorkspaceJob(ctx.id());
        var here = here(ctx.id());
        var offered = catalog.offered();
        return offered.values().stream()
                .map(entry -> {
                    var ref = ref(entry, here.get(entry.key()));
                    var content = entry.content();
                    return new CatalogItemDTO(
                            ref.key(),
                            ref.kind(),
                            ref.type(),
                            ref.name(),
                            ref.taken(),
                            ref.keyInUse(),
                            content.text().summary(),
                            content.icon(),
                            content.color(),
                            helpers(entry, offered, here));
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
        var here = here(ctx.id());
        var ref = ref(entry, here.get(key));
        var content = entry.content();
        return new OfferedLearningDTO(
                key,
                ref.kind(),
                ref.type(),
                ref.taken(),
                ref.keyInUse(),
                content.icon(),
                content.color(),
                shown(content.text()),
                tag(entry, offered),
                helpers(entry, offered, here));
    }

    private static List<CatalogRefDTO> helpers(
            LearningCatalog.Entry of, Map<String, LearningCatalog.Entry> offered, Map<String, Entry> here) {
        return of.content().helpedBy().stream()
                .map(offered::get)
                .filter(Objects::nonNull)
                .map(helper -> ref(helper, here.get(helper.key())))
                .toList();
    }

    private static ShownTextDTO shown(LearningContentDTO text) {
        return shown(text, false);
    }

    private static ShownTextDTO shown(LearningContentDTO text, boolean placeHidden) {
        return new ShownTextDTO(
                text.name(),
                text.summary(),
                text.page(),
                text.pictures().stream()
                        .map(picture -> new ShownPictureDTO(
                                picture.fileName(), picture.svg(), CanonicalDigest.sha256Hex(picture.svg())))
                        .toList(),
                text.doneWhen(),
                text.minutes(),
                text.source(),
                text.webAddress(),
                placeHidden ? null : text.place(),
                placeHidden);
    }

    private static CatalogRefDTO ref(LearningCatalog.Entry entry, @Nullable Entry here) {
        boolean taken = isTaken(entry, here);
        return new CatalogRefDTO(
                entry.key(),
                entry.type().kind(),
                entry.type(),
                entry.content().text().name(),
                taken,
                here != null && !taken);
    }

    /** An own entry with the key of the catalog is about something else, and so is one of another type. */
    private static boolean isTaken(LearningCatalog.Entry entry, @Nullable Entry here) {
        return here != null && here.catalogKey() != null && here.type() == entry.type();
    }

    /**
     * Takes an entry and everything that helps with it, step by step, as far as the workspace does not have it yet.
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
                            + ", so it cannot take the one of the catalog.",
                    null);
        if (!tag(wanted, offered).equals(offeredTag))
            throw ProblemType.CHANGED_SINCE_SHOWN.conflict(
                    "The text of the catalog changed after you opened it. Read it again.", null);
        for (var added : copy(ctx.id(), withHelpers(wanted, offered), offered))
            audit.record(ConfigAuditEntry.created(
                    ConfigAuditEntityType.LEARNING_ENTRY, added, ctx.id(), entries.snapshot(ctx.id(), added)));
    }

    /** The entry first, then everything that helps with it, step by step. */
    private static List<LearningCatalog.Entry> withHelpers(
            LearningCatalog.Entry wanted, Map<String, LearningCatalog.Entry> offered) {
        var all = new LinkedHashSet<>(List.of(wanted));
        var open = new ArrayDeque<>(all);
        while (!open.isEmpty())
            for (var key : open.remove().content().helpedBy()) {
                var helper = offered.get(key);
                if (helper != null && all.add(helper)) open.add(helper);
            }
        return List.copyOf(all);
    }

    /**
     * Copies the entries that the workspace does not have, and answers their ids. Each new one gets its links to what
     * came from the catalog. A link between two entries that were here stays as the admins left it.
     */
    private List<Long> copy(
            long workspace, Collection<LearningCatalog.Entry> wanted, Map<String, LearningCatalog.Entry> offered) {
        var before = here(workspace).keySet();
        var added = entries.addFromCatalog(
                workspace,
                wanted.stream()
                        .filter(entry -> !before.contains(entry.key()))
                        .map(entry -> new Shipped(
                                entry.key(),
                                entry.type(),
                                entry.content().icon(),
                                entry.content().color(),
                                entry.content().text()))
                        .toList());
        var here = here(workspace);
        var helps = new ArrayList<Help>();
        for (var target : offered.values()) {
            if (!isTaken(target, here.get(target.key()))) continue;
            for (var key : target.content().helpedBy()) {
                var helper = offered.get(key);
                if (helper == null || (before.contains(key) && before.contains(target.key()))) continue;
                var from = here.get(key);
                if (from != null && isTaken(helper, from)) helps.add(new Help(key, target.key()));
            }
        }
        links.addAll(workspace, helps);
        return added;
    }

    /**
     * Runs before the commit that creates the workspace, so no workspace exists without its entries. It runs before the
     * listeners without an order, because the Workflows of the workspace name these entries.
     */
    @Order(0)
    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    @Transactional(propagation = Propagation.MANDATORY)
    public void onWorkspaceCreated(WorkspaceCreatedEvent event) {
        long workspace = event.workspaceId();
        if (workspaces.findByIdForUpdate(workspace).isEmpty())
            throw new EntityNotFoundException("Workspace", workspace);
        owners.ofWorkspaceJob(workspace);
        if (!entries.installing(workspace)) return;
        var offered = catalog.offered();
        copy(workspace, offered.values(), offered);
    }

    private record Waiting(Entry entry, Version current, LearningContentDTO base, LearningContentDTO offered) {}

    private record Compared(List<Waiting> waiting, Set<Long> drafts) {}

    public List<LearningReleaseDTO> releases(WorkspaceContext ctx) {
        return releases(ctx, null);
    }

    public LearningReleaseDTO release(WorkspaceContext ctx, String key) {
        return releases(ctx, key).stream()
                .findFirst()
                .orElseThrow(() -> new EntityNotFoundException("Newer catalog text", key));
    }

    /**
     * The words in use can name a place, and the answer asks its tool after the read.
     *
     * @param key of the only entry to compare, or null for all
     */
    private List<LearningReleaseDTO> releases(WorkspaceContext ctx, @Nullable String key) {
        var compared = Objects.requireNonNull(transactions.execute(_ -> compared(ctx, key)));
        var hidden = places.hidden(
                ctx,
                compared.waiting().stream().map(waiting -> waiting.current().content()));
        return compared.waiting().stream()
                .map(waiting -> new LearningReleaseDTO(
                        waiting.entry().key(),
                        waiting.entry().type().kind(),
                        waiting.entry().type(),
                        shown(
                                waiting.current().content(),
                                hidden.test(waiting.current().content())),
                        shown(waiting.base()),
                        shown(waiting.offered()),
                        !Objects.equals(
                                waiting.entry().currentVersionId(),
                                waiting.entry().catalogVersionId()),
                        compared.drafts().contains(waiting.entry().id()),
                        waiting.current().number(),
                        tag(waiting.offered())))
                .toList();
    }

    private Compared compared(WorkspaceContext ctx, @Nullable String key) {
        owners.ofWorkspaceJob(ctx.id());
        var offered = catalog.words();
        var here = (key == null ? entries.all(ctx.id()).stream() : entries.find(ctx.id(), key).stream())
                .filter(entry -> entry.state() != LearningState.ARCHIVED)
                .toList();
        var versions = versions(ctx, here);
        return new Compared(
                here.stream()
                        .map(entry -> waiting(entry, offered, versions))
                        .filter(Objects::nonNull)
                        .toList(),
                entries.withDraft(ctx.id()));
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
        var texts = withHelpers(entry, offered).stream()
                .map(LearningCatalog.Entry::content)
                .toList();
        return CanonicalDigest.sha256Hex(json.writeValueAsString(texts));
    }

    private Map<String, Entry> here(long workspace) {
        return entries.all(workspace).stream().collect(Collectors.toMap(Entry::key, Function.identity()));
    }
}
