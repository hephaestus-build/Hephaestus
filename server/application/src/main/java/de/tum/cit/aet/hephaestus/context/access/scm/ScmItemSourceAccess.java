package de.tum.cit.aet.hephaestus.context.access.scm;

import de.tum.cit.aet.hephaestus.accounts.account.people.People;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.context.access.spi.ItemReadRule;
import de.tum.cit.aet.hephaestus.context.access.spi.ItemReadRule.Identity;
import de.tum.cit.aet.hephaestus.context.access.spi.ItemReadRule.Indexed;
import de.tum.cit.aet.hephaestus.context.access.spi.ItemReadRule.Kind;
import de.tum.cit.aet.hephaestus.context.access.spi.ItemReadRule.WorkRow;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.ScmPersonSourceIdentityContributor;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.PullRequestContentSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.RepositoryTreeContentSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemQueryRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemQueryRepository.Node;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmRepositoryAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredReview;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PartlyWrittenItems;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceReadAudience;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceSuppressions;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.cache.SnapshotMemo;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Reads current access and consent only; historical content remains in retained custody. Only the subjects of the work
 * decide whether AI may read it: its author, or the reviewer of a submitted review. The authors of a pull request's
 * change decide only whether AI may read the change. Capture leaves out the words of anyone else who refuses (ADR 0178
 * § Update — 2026-12-22).
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ScmItemSourceAccess implements PartlyWrittenItems {
    public static final ItemReadRule READS = new ItemReadRule(Map.of(
            ScmItemEvents.REPOSITORY,
            Kind.REPOSITORY,
            ScmItemEvents.PROJECT,
            Kind.REPOSITORY,
            ScmItemEvents.WORK_ITEM,
            Kind.ISSUE,
            ScmItemEvents.MERGE_REQUEST,
            Kind.PULL_REQUEST,
            ScmItemEvents.ISSUE,
            Kind.ISSUE,
            ScmItemEvents.PULL_REQUEST,
            Kind.PULL_REQUEST,
            ScmItemEvents.PULL_REQUEST_REVIEW,
            Kind.REVIEW));

    private final ScmItemAccess items;
    private final ScmItemQueryRepository selections;
    private final StoredWorkReader stored;
    private final ScmRepositoryAccess access;
    private final ScmPersonSourceIdentityContributor contributors;
    private final Removals removals;
    private final SourceSuppressions sourceSuppressions;
    private final PersonIdentityResolver identities;
    private final People accounts;
    /**
     * Each item's verdict per audience, once per read-only snapshot. A page read checks the same items in several of
     * its parts, and in one snapshot each check reads the same rows. Outside one, every check reads again: a monitor
     * removal or a transfer can commit between two checks.
     */
    private final SnapshotMemo<Permit, Boolean> verdicts = new SnapshotMemo<>(Boolean.class);

    private record Permit(ItemRef item, SourceReadAudience audience) {}

    @Override
    public Set<ItemKind> kinds() {
        return READS.kinds();
    }

    @Override
    @Transactional(readOnly = true)
    public boolean permits(ItemRef item, SourceUsePurpose purpose) {
        Objects.requireNonNull(purpose);
        return verdict(item, SourceReadAudience.PROCESSING, new Direct());
    }

    @Override
    @Transactional(readOnly = true)
    public boolean permits(ItemRef item, SourceUsePurpose purpose, SourceReadAudience audience) {
        Objects.requireNonNull(purpose);
        return verdict(item, Objects.requireNonNull(audience), new Direct());
    }

    @Override
    @Transactional(readOnly = true, propagation = Propagation.MANDATORY)
    public Map<ItemRef, BooleanSupplier> prepareChecks(
            Collection<ItemRef> refs, SourceUsePurpose purpose, SourceReadAudience audience) {
        Objects.requireNonNull(purpose);
        Objects.requireNonNull(audience);
        if (refs.isEmpty()) return Map.of();
        long workspaceId = refs.iterator().next().workspaceId();
        var facts = new Read(
                workspaceId,
                refs.stream().filter(ref -> ref.workspaceId() == workspaceId).toList());
        Map<ItemRef, BooleanSupplier> checks = new HashMap<>();
        for (var ref : refs) {
            if (ref.workspaceId() != workspaceId) continue;
            checks.put(ref, () -> verdict(ref, audience, facts));
        }
        return checks;
    }

    @Override
    public boolean checksParents() {
        return true;
    }

    /** The part is the change: its authors decide about it, and they need not be a subject of the item. */
    @Override
    @Transactional(readOnly = true)
    public Set<ItemRef> partlyWithheld(Collection<ItemRef> refs, SourceReadAudience audience) {
        if (refs.isEmpty()) return Set.of();
        long workspaceId = refs.iterator().next().workspaceId();
        // Each person is read once, however many of the items they contributed to.
        var facts = new Read(workspaceId, List.of());
        return affected(
                refs,
                (kind, ids) -> contributors.changeSubjects(workspaceId, kind.value(), ids).entrySet().stream()
                        .filter(row -> row.getValue().stream()
                                .anyMatch(identity -> refusesOrConflicts(identity, audience, facts)))
                        .map(Map.Entry::getKey)
                        .collect(Collectors.toSet()));
    }

    @Override
    @Transactional(readOnly = true)
    public Set<ItemRef> partlyErased(Collection<ItemRef> refs) {
        return affected(refs, (kind, ids) -> contributors.sourcesOfErasedChangeAuthors(kind.value(), ids));
    }

    private Set<ItemRef> affected(Collection<ItemRef> refs, BiFunction<ItemKind, Set<Long>, Set<Long>> lookup) {
        if (refs.isEmpty()) return Set.of();
        var rows = connected(
                refs.iterator().next().workspaceId(),
                refs.stream().map(ItemRef::itemId).distinct().toList());
        Set<ItemRef> withheld = new HashSet<>();
        Map<ItemKind, Map<ItemRef, Long>> selected = new HashMap<>();
        for (var ref : refs) {
            var row = rows.get(ref.itemId());
            if (row == null || !ref.equals(reference(row))) withheld.add(ref);
            else
                selected.computeIfAbsent(ref.kind(), ignored -> new HashMap<>()).put(ref, row.getRowId());
        }
        selected.forEach((kind, items) -> {
            var affected = lookup.apply(kind, Set.copyOf(items.values()));
            items.forEach((item, row) -> {
                if (affected.contains(row)) withheld.add(item);
            });
        });
        return withheld;
    }

    private Map<Long, Node> connected(long workspace, List<Long> ids) {
        return selections.nodes(workspace, ids).stream()
                .filter(row ->
                        row.getWorkspaceId() == workspace && !row.getRemoved() && row.getConnectedServerId() != null)
                .collect(Collectors.toMap(Node::getId, Function.identity()));
    }

    private static ItemRef reference(Node row) {
        return new ItemRef(row.getWorkspaceId(), row.getId(), new ItemKind(row.getKind()), row.getConnectionId());
    }

    /** The authors and co-authors of a commit, not a person who only committed it. */
    @Override
    @Transactional(readOnly = true)
    public Map<Long, Set<Long>> itemsPartlyWrittenBy(PersonScope person) {
        Map<Long, Set<Long>> items = new HashMap<>();
        contributors.sourcesWithChangeBy(person).forEach((kind, ids) -> {
            for (var selection : selections.selected(List.of(kind), ids.toArray(Long[]::new)))
                items.computeIfAbsent(selection.workspaceId(), ignored -> new HashSet<>())
                        .add(selection.itemId());
        });
        return items;
    }

    @Override
    public boolean readsWithholdablePart(Set<SourceKind> consulted, Collection<String> citedPaths) {
        return consulted.contains(PullRequestContentSource.DIFF)
                || consulted.contains(RepositoryTreeContentSource.KIND)
                || citedPaths.stream().anyMatch(path -> path.startsWith(PullRequestContentSource.COMMITS_FILE));
    }

    private static boolean refusesOrConflicts(PersonIdentity identity, SourceReadAudience audience, Facts facts) {
        try {
            return ItemReadRule.writerRefusal(writer(identity, facts), audience).isPresent();
        } catch (ResponseStatusException conflict) {
            if (conflict.getStatusCode().value() == HttpStatus.CONFLICT.value()) return true;
            throw conflict;
        }
    }

    private boolean verdict(ItemRef item, SourceReadAudience audience, Facts facts) {
        return verdicts.get(new Permit(item, audience), () -> permitsItem(item, audience, facts));
    }

    private static ItemReadRule.Writer writer(PersonIdentity identity, Facts facts) {
        if (facts.personSuppressed(identity)) return Identity.REMOVED;
        var accountId = facts.accountFor(identity);
        if (accountId.isEmpty()) return Identity.UNLINKED;
        var profile = facts.account(accountId.get());
        if (profile.isEmpty()) return Identity.MISSING_ACCOUNT;
        var person = profile.get();
        if (facts.accountSuppressed(person.id())) return Identity.REMOVED;
        return new ItemReadRule.Profile(person.status(), person.aiChoice());
    }

    private ItemReadRule.Writers writers(ItemRef item, SourceReadAudience audience, Facts facts) {
        var subjects = facts.subjects(item.workspaceId(), item.kind(), facts.rowId(item));
        var people = new ArrayList<ItemReadRule.Writer>();
        for (var identity : subjects) {
            var person = writer(identity, facts);
            people.add(person);
            if (ItemReadRule.writerRefusal(person, audience).isPresent()) break;
        }
        return new ItemReadRule.Writers(audience, subjects.size(), people);
    }

    private boolean permitsItem(ItemRef item, SourceReadAudience audience, Facts facts) {
        var kind = READS.kindOf(item.kind());
        if (kind.isEmpty()) return false;
        try {
            var source = indexed(item, facts);
            if (READS.sourceRefusal(source, kind.get()).isPresent()) return false;
            Optional<? extends ItemReadRule.Facts> read = switch (kind.get()) {
                case REPOSITORY -> repository(source, facts);
                case ISSUE, PULL_REQUEST ->
                    work(source, facts).map(row -> new ItemReadRule.Work(row, writers(item, audience, facts)));
                case REVIEW -> review(source, audience, facts);
                case BOARD, THREAD, DOCUMENT -> Optional.empty();
            };
            return READS.decide(read.isPresent() ? read.get() : ItemReadRule.Missing.UNAVAILABLE)
                    .allowed();
        } catch (ItemCaptureException unavailable) {
            return false;
        } catch (ResponseStatusException conflict) {
            if (conflict.getStatusCode().value() == HttpStatus.CONFLICT.value()) return false;
            throw conflict;
        }
    }

    private Indexed indexed(ItemRef item, Facts facts) {
        long source = facts.rowId(item);
        return new Indexed(item, facts.sourceSuppressed(item.workspaceId(), item.kind(), source));
    }

    private Optional<ItemReadRule.Repository> parentRepository(ItemRef item, Facts facts) {
        var parent = indexed(
                facts.parent(
                        item, "GITLAB".equals(item.sourceTool()) ? ScmItemEvents.PROJECT : ScmItemEvents.REPOSITORY),
                facts);
        if (READS.sourceRefusal(parent, Kind.REPOSITORY).isPresent()) return Optional.empty();
        return repository(parent, facts);
    }

    private Optional<ItemReadRule.Repository> repository(Indexed source, Facts facts) {
        return facts.repository(facts.rowId(source.item())).map(row -> {
            // Monitoring or the connection can change between checks in the same batch.
            var item = source.item();
            var grant =
                    access.authorize(item.workspaceId(), ScmItemAccess.connectionId(item), row, facts.provider(row));
            ScmItemAccess.requireOrigin(item, grant);
            return new ItemReadRule.Repository(source, true);
        });
    }

    private Optional<WorkRow> work(Indexed source, Facts facts) {
        var item = source.item();
        // A transfer can commit between checks of two items in the same read.
        return parentRepository(item, facts)
                .flatMap(parent -> items.work(item.kind(), facts.rowId(item))
                        .filter(row -> Objects.equals(
                                row.repositoryId(), facts.rowId(parent.source().item())))
                        .map(row -> new WorkRow(
                                source,
                                parent,
                                row.deleted(),
                                parent.source().item().itemId())))
                .filter(row -> READS.workRefusal(row).isEmpty());
    }

    private Optional<ItemReadRule.Review> review(Indexed source, SourceReadAudience audience, Facts facts) {
        var item = source.item();
        var parent = indexed(facts.parent(item, ScmItemEvents.PULL_REQUEST), facts);
        if (READS.sourceRefusal(parent, Kind.PULL_REQUEST).isPresent()) return Optional.empty();
        // The parent contributes its current row, not its authors.
        return work(parent, facts)
                .flatMap(pull -> facts.review(facts.rowId(item))
                        .filter(review -> review.changeId() == facts.rowId(parent.item()))
                        .map(review -> new ItemReadRule.ReviewRow(
                                source, pull, parent.item().itemId())))
                .filter(row -> READS.reviewRefusal(row).isEmpty())
                .map(row -> new ItemReadRule.Review(row, writers(item, audience, facts)));
    }

    /** What the checks of {@link #permitsItem} read, one lookup per question. */
    private abstract static class Facts {
        abstract long rowId(ItemRef item);

        abstract ItemRef parent(ItemRef item, ItemKind kind);

        abstract boolean sourceSuppressed(long workspaceId, ItemKind kind, long source);

        abstract Optional<StoredRepository> repository(long id);

        abstract Optional<StoredReview> review(long id);

        abstract IdentityProviderLookup.Provider provider(StoredRepository repository);

        abstract List<PersonIdentity> subjects(long workspaceId, ItemKind kind, long source);

        abstract boolean personSuppressed(PersonIdentity identity);

        abstract Optional<Long> accountFor(PersonIdentity identity);

        abstract Optional<People.AccountView> account(long id);

        abstract boolean accountSuppressed(long id);
    }

    /** Each lookup as its own query: the check of one item. */
    private final class Direct extends Facts {
        private final Map<ItemRef, Long> rows = new HashMap<>();

        @Override
        public long rowId(ItemRef item) {
            return rows.computeIfAbsent(item, ref -> {
                items.require(ref);
                return items.rowId(ref);
            });
        }

        @Override
        public ItemRef parent(ItemRef item, ItemKind kind) {
            return items.parent(item, kind);
        }

        @Override
        public boolean sourceSuppressed(long workspaceId, ItemKind kind, long source) {
            return sourceSuppressions.isSuppressed(workspaceId, kind.value(), source);
        }

        @Override
        public Optional<StoredRepository> repository(long id) {
            return stored.repository(id);
        }

        @Override
        public Optional<StoredReview> review(long id) {
            return stored.review(id);
        }

        @Override
        public IdentityProviderLookup.Provider provider(StoredRepository repository) {
            return access.provider(repository);
        }

        @Override
        public List<PersonIdentity> subjects(long workspaceId, ItemKind kind, long source) {
            return contributors.subjectsForSource(workspaceId, kind.value(), source);
        }

        @Override
        public boolean personSuppressed(PersonIdentity identity) {
            return removals.isRemoved(identity.serverId(), identity.subject(), identity.teamId());
        }

        @Override
        public Optional<Long> accountFor(PersonIdentity identity) {
            return identities.accountFor(identity);
        }

        @Override
        public Optional<People.AccountView> account(long id) {
            return accounts.find(id);
        }

        @Override
        public boolean accountSuppressed(long id) {
            return removals.removedAccounts(Set.of(id)).contains(id);
        }
    }

    /**
     * The same lookups for many items of one workspace. Items, their parents, source suppression and subjects
     * are each read for all items of a kind at once; a repository, its provider, a person and an account are each read
     * once, however many items share them. A lookup that fails fails again for each item that asks, as it would alone.
     */
    private final class Read extends Facts {
        private final long workspaceId;
        private final Map<Long, Node> indexed = new HashMap<>();
        private final Map<ItemKind, Set<Long>> sources = new HashMap<>();
        private final BySource<Boolean> suppressedSources;
        private final BySource<List<PersonIdentity>> people;
        private final Map<Long, Optional<StoredRepository>> repositoryRows = new HashMap<>();
        private final Map<Long, Optional<StoredReview>> reviewRows = new HashMap<>();
        private final Map<Long, IdentityProviderLookup.Provider> providerRows = new HashMap<>();
        private final Map<PersonIdentity, Boolean> suppressedPeople = new HashMap<>();
        private final Map<PersonIdentity, Outcome<Optional<Long>>> owners = new HashMap<>();
        private final Map<Long, Optional<People.AccountView>> accountRows = new HashMap<>();
        private final Map<Long, Boolean> suppressedAccounts = new HashMap<>();

        Read(long workspaceId, List<ItemRef> refs) {
            this.workspaceId = workspaceId;
            suppressedSources = new BySource<>((kind, ids) -> {
                var suppressed = sourceSuppressions.suppressed(workspaceId, kind.value(), ids);
                Map<Long, Boolean> answers = new HashMap<>();
                ids.forEach(id -> answers.put(id, suppressed.contains(id)));
                return answers;
            });
            people = new BySource<>((kind, ids) -> contributors.subjectsForSources(workspaceId, kind.value(), ids));
            // An item, its parent and a review's pull request's repository: at most three levels.
            Set<Long> wanted = refs.stream().map(ItemRef::itemId).collect(Collectors.toSet());
            for (int level = 0; level < 3 && !wanted.isEmpty(); level++) {
                var rows = connected(workspaceId, List.copyOf(wanted));
                indexed.putAll(rows);
                wanted = rows.values().stream()
                        .map(Node::getParentId)
                        .filter(Objects::nonNull)
                        .filter(id -> !indexed.containsKey(id))
                        .collect(Collectors.toSet());
            }
            for (var row : indexed.values())
                sources.computeIfAbsent(new ItemKind(row.getKind()), ignored -> new HashSet<>())
                        .add(row.getRowId());
            var repositoryIds = new HashSet<>(sources.getOrDefault(ScmItemEvents.REPOSITORY, Set.of()));
            repositoryIds.addAll(sources.getOrDefault(ScmItemEvents.PROJECT, Set.of()));
            if (!repositoryIds.isEmpty()) {
                var found = stored.repositories(repositoryIds).stream()
                        .collect(Collectors.toMap(StoredRepository::id, Function.identity()));
                repositoryIds.forEach(id -> repositoryRows.put(id, Optional.ofNullable(found.get(id))));
            }
            var reviewIds = sources.getOrDefault(ScmItemEvents.PULL_REQUEST_REVIEW, Set.of());
            var reviews = stored.reviews(reviewIds).stream()
                    .collect(Collectors.toMap(review -> Objects.requireNonNull(review.id()), Function.identity()));
            reviewIds.forEach(id -> reviewRows.put(id, Optional.ofNullable(reviews.get(id))));
        }

        private Node selected(ItemRef item) {
            checkWorkspace(item.workspaceId());
            var row = indexed.get(item.itemId());
            if (row == null || !item.equals(reference(row))) throw ScmItemAccess.invisible();
            return row;
        }

        @Override
        public long rowId(ItemRef item) {
            return selected(item).getRowId();
        }

        @Override
        public ItemRef parent(ItemRef item, ItemKind kind) {
            var parentId = selected(item).getParentId();
            var parent = parentId == null ? null : indexed.get(parentId);
            if (parent == null
                    || !kind.value().equals(parent.getKind())
                    || !Objects.equals(item.connectionId(), parent.getConnectionId())
                    || !Objects.equals(item.sourceTool(), parent.getTool())) throw ScmItemAccess.invisible();
            return reference(parent);
        }

        @Override
        public boolean sourceSuppressed(long workspaceId, ItemKind kind, long source) {
            checkWorkspace(workspaceId);
            return suppressedSources.get(kind, source);
        }

        @Override
        public Optional<StoredRepository> repository(long id) {
            return repositoryRows.computeIfAbsent(id, stored::repository);
        }

        @Override
        public Optional<StoredReview> review(long id) {
            return reviewRows.computeIfAbsent(id, stored::review);
        }

        @Override
        public IdentityProviderLookup.Provider provider(StoredRepository repository) {
            return providerRows.computeIfAbsent(repository.serverId(), id -> access.provider(repository));
        }

        @Override
        public List<PersonIdentity> subjects(long workspaceId, ItemKind kind, long source) {
            checkWorkspace(workspaceId);
            return people.get(kind, source);
        }

        @Override
        public boolean personSuppressed(PersonIdentity identity) {
            return suppressedPeople.computeIfAbsent(
                    identity, key -> removals.isRemoved(key.serverId(), key.subject(), key.teamId()));
        }

        @Override
        public Optional<Long> accountFor(PersonIdentity identity) {
            return owners.computeIfAbsent(identity, key -> Outcome.of(() -> identities.accountFor(key)))
                    .get();
        }

        @Override
        public Optional<People.AccountView> account(long id) {
            return accountRows.computeIfAbsent(id, accounts::find);
        }

        @Override
        public boolean accountSuppressed(long id) {
            return suppressedAccounts.computeIfAbsent(
                    id, key -> removals.removedAccounts(Set.of(key)).contains(key));
        }

        private void checkWorkspace(long other) {
            if (other != workspaceId) throw new IllegalStateException("One read covers one workspace");
        }

        /**
         * One answer per source of a kind. The first question about a kind reads every stored source of it; a source
         * asked later without an answer is read with the other unanswered ones then.
         */
        private final class BySource<T> {
            private final BiFunction<ItemKind, Set<Long>, Map<Long, T>> read;
            private final Map<ItemKind, Map<Long, T>> answers = new HashMap<>();

            BySource(BiFunction<ItemKind, Set<Long>, Map<Long, T>> read) {
                this.read = read;
            }

            T get(ItemKind kind, long source) {
                var known = answers.computeIfAbsent(kind, ignored -> new HashMap<>());
                var answer = known.get(source);
                if (answer != null) return answer;
                Set<Long> unanswered = new HashSet<>(sources.getOrDefault(kind, Set.of()));
                unanswered.add(source);
                unanswered.removeAll(known.keySet());
                known.putAll(read.apply(kind, unanswered));
                return Objects.requireNonNull(known.get(source));
            }
        }
    }

    /** A lookup's value, or the exception it raised, so that each item that asks sees the same. */
    private record Outcome<T>(@Nullable T value, @Nullable RuntimeException failure) {
        static <T> Outcome<T> of(Supplier<T> lookup) {
            try {
                return new Outcome<>(lookup.get(), null);
            } catch (RuntimeException failed) {
                return new Outcome<>(null, failed);
            }
        }

        T get() {
            if (failure != null) throw failure;
            return Objects.requireNonNull(value);
        }
    }
}
