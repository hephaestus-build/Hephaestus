package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.people.People;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustodyQuery;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.model.Problem;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemCustody;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.runtime.RunResultCustody;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultProofAccess;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSourceAccess;
import de.tum.cit.aet.hephaestus.work.spi.SourceReadAudience;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Decides whether a stored result, and the feedback that rests on it, may be read for a purpose. The fences are the
 * work item's source, erasure and suppression, the capture's copy custody, and the AI choice of the person the result
 * is about.
 *
 * <p>An AI choice governs processing of a person's own work and the feedback about them (ADR 0178, amendment of
 * 2026-12-10). The developer whom the result is about refuses it with <b>No AI</b>, for a read by or for AI, or while
 * their account is blocked ({@link ResultWorkRefusals#developerPermits}). A person whom the capture only quotes has no
 * such say: their later No AI choice or account block does not refuse another developer's result. A person who made the
 * change that the result could read does. An erasure refuses for both: a copied person whose account is being erased or
 * was erased, or whom a suppression covers, refuses it. The work item's
 * source owner applies its own rules to the people on that item ({@link ItemSourceAccess}). A person who keeps a part of
 * the work from AI refuses each result that could read that part ({@link ResultWorkRefusals#readsWithheldPart}).
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@NamedInterface(name = "result", propagate = false)
public class ResultSourceAuthorization implements ResultProofAccess {
    private final ProductItemQuery items;
    private final ReviewItemRepository assignments;
    private final HistoryCustodyQuery custody;
    private final ResultRepository results;
    private final ReviewItemCustody custodies;
    private final ClasspathSourceCatalogRegistry sources;
    private final Removals removals;
    private final PersonIdentityResolver people;
    private final People accounts;
    private final ProblemRepository problems;
    private final WorkItems itemRows;
    private final ResultWorkRefusals refusals;
    private final RunResultCustody runtime;

    public HistoryCustody custody(ResultFacts result) {
        return custody(result, lookups(result.workspaceId()));
    }

    private HistoryCustody custody(ResultFacts result, Lookups lookups) {
        var retained = lookups.retainedCustody(result);
        if (retained.size() == 1) return retained.getFirst();
        if (retained.size() > 1) return new HistoryCustody(false, true, List.of(), List.of(), List.of());
        var job = lookups.producingJob(result);
        if (job == null) {
            var complete = lookups.permitsRun(result);
            return new HistoryCustody(complete, false, List.of(), List.of(), List.of());
        }
        return lookups.receipts.computeIfAbsent(job, ignored -> custody.find(result.workspaceId(), List.of(job)));
    }

    static boolean produced(ResultFacts result, ReviewItem assignment) {
        return assignment.getState() == ReviewItemState.JUDGED
                && assignment.getWorkspaceId() == result.workspaceId()
                && assignment.getReviewId().equals(result.reviewId())
                && assignment.getItemId() == result.itemId()
                && assignment.getPracticeId() == result.practiceId();
    }

    @Transactional(readOnly = true)
    public boolean authorized(ResultFacts result, HistoryCustody facts, SourceUsePurpose purpose) {
        return authorized(result, facts, purpose, SourceReadAudience.PROCESSING, lookups(result.workspaceId()));
    }

    private boolean authorized(
            ResultFacts result,
            HistoryCustody facts,
            SourceUsePurpose purpose,
            SourceReadAudience audience,
            Lookups lookups) {
        if (!facts.complete()) return false;
        if (!ResultWorkRefusals.developerPermits(result, audience, lookups)) return false;
        if (!sourceAuthorized(result, facts, purpose, audience, lookups)) return false;
        return custodyAuthorized(
                result.workspaceId(), ResultWorkRefusals.developers(result), facts, purpose, audience, lookups);
    }

    /**
     * The results a person's standing may be read off: their own on the Practice profile, and everyone's as counts on
     * Practices across the workspace. The tenant, source, erasure, suppression, account and custody fences are those
     * of {@link #authorized} and {@link #permitsHistory} for {@link SourceUsePurpose#PRACTICE_FEEDBACK_DELIVERY}.
     *
     * <p>Only the AI choice does not apply. <b>No AI</b> refuses new AI processing of a person's work and new feedback
     * about them; a standing read off reviews that already ran is neither (ADR 0093). Nothing this admits becomes
     * quotable, deliverable or model context: it is not part of {@link ResultProofAccess}, which every AI and
     * delivery reader uses, and those readers keep the full check.
     */
    @Transactional(readOnly = true)
    public Set<UUID> permitsHumanStanding(long workspaceId, Collection<ResultFacts> rows) {
        return admitted(
                workspaceId,
                rows,
                SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY,
                SourceReadAudience.HUMAN_RECORDED_STANDING,
                true);
    }

    @Override
    @Transactional(readOnly = true)
    public Set<UUID> permitsAll(long workspaceId, Collection<ResultFacts> rows, SourceUsePurpose purpose) {
        return admitted(workspaceId, rows, purpose, SourceReadAudience.PROCESSING, false);
    }

    @Override
    @Transactional(readOnly = true)
    public Set<UUID> permitsAllHistory(long workspaceId, Collection<ResultFacts> rows, SourceUsePurpose purpose) {
        if (!ResultProofAccess.readsHistory(purpose)) return Set.of();
        return admitted(workspaceId, rows, purpose, SourceReadAudience.PROCESSING, true);
    }

    /**
     * Rows that share a work item, a source, a person, an account or a capture job look each up once, and the rows'
     * assignments and problems load in a bounded number of queries rather than one per row.
     *
     * @param history whether a row recorded before the current result model is read as history
     */
    private Set<UUID> admitted(
            long workspaceId,
            Collection<ResultFacts> rows,
            SourceUsePurpose purpose,
            SourceReadAudience audience,
            boolean history) {
        var owned = rows.stream()
                .filter(result -> result.workspaceId() == workspaceId)
                .toList();
        if (owned.isEmpty()) return Set.of();
        var lookups = lookups(workspaceId);
        var custody = prefetchedCustody(workspaceId, owned, lookups);
        if (history)
            lookups.prefetchErasedHistory(
                    workspaceId,
                    owned.stream()
                            .filter(result -> ResultProofAccess.readsAsHistory(result, purpose))
                            .toList());
        Set<UUID> permitted = new HashSet<>();
        for (var result : owned) {
            var facts = Objects.requireNonNull(custody.get(result.id()));
            boolean admitted = (history && ResultProofAccess.readsAsHistory(result, purpose))
                    ? historyAuthorized(result, facts, purpose, audience, lookups)
                    : authorized(result, facts, purpose, audience, lookups);
            if (admitted) permitted.add(result.id());
        }
        return permitted;
    }

    /** One row's {@link #custody}, and whether {@link #authorized} admits it. */
    @NamedInterface(name = "result", propagate = false)
    public record Check(HistoryCustody custody, boolean permitted) {}

    /**
     * {@link #custody} and {@link #authorized} of each of {@code rows} for {@code purpose}, decided as one read like
     * {@link #permitsAll}: every row passes every fence, and the rows share only the lookups. Rows of another
     * workspace are left out.
     */
    @Transactional(readOnly = true)
    public Map<UUID, Check> checkAll(long workspaceId, Collection<ResultFacts> rows, SourceUsePurpose purpose) {
        var owned = rows.stream()
                .filter(result -> result.workspaceId() == workspaceId)
                .toList();
        if (owned.isEmpty()) return Map.of();
        var lookups = lookups(workspaceId);
        var custody = prefetchedCustody(workspaceId, owned, lookups);
        Map<UUID, Check> checked = new HashMap<>();
        for (var result : owned) {
            var facts = Objects.requireNonNull(custody.get(result.id()));
            checked.put(
                    result.id(),
                    new Check(facts, authorized(result, facts, purpose, SourceReadAudience.PROCESSING, lookups)));
        }
        return checked;
    }

    /** Each row's custody, read after the rows' assignments and problems and before what its checks read. */
    private Map<UUID, HistoryCustody> prefetchedCustody(long workspaceId, List<ResultFacts> owned, Lookups lookups) {
        lookups.prefetch(workspaceId, owned);
        // Every producing job's receipt in one batch, not one fenced read per job.
        var jobs = owned.stream()
                .map(result -> lookups.receiptJob(result))
                .filter(Objects::nonNull)
                .filter(job -> !lookups.receipts.containsKey(job))
                .distinct()
                .toList();
        if (!jobs.isEmpty()) lookups.receipts.putAll(this.custody.findEach(workspaceId, jobs));
        lookups.readRunCustody(workspaceId, owned);
        Map<UUID, HistoryCustody> custody = new HashMap<>();
        for (var result : owned) custody.put(result.id(), custody(result, lookups));
        lookups.prefetchChecks(workspaceId, owned, custody.values());
        return custody;
    }

    /** The read that {@link #asOneRead} opened on this thread, if any. */
    private static final ThreadLocal<@Nullable OneRead> ACTIVE_READ = new ThreadLocal<>();

    private record OneRead(ResultSourceAuthorization owner, long workspaceId, Lookups lookups) {}

    /**
     * Runs {@code read} as one read of the workspace: every check inside it shares its lookups, so a work item,
     * source, person, account or capture job that several checks reach is looked up once. A read this instance already
     * opened for the workspace on this thread is joined. The lookups are dropped when the outermost read returns, so no
     * later read sees an answer of this one.
     */
    @Override
    public <T> T asOneRead(long workspaceId, Supplier<T> read) {
        var open = ACTIVE_READ.get();
        if (joins(open, workspaceId)) return read.get();
        ACTIVE_READ.set(new OneRead(this, workspaceId, new Lookups()));
        try {
            return read.get();
        } finally {
            if (open == null) ACTIVE_READ.remove();
            else ACTIVE_READ.set(open);
        }
    }

    private Lookups lookups(long workspaceId) {
        var open = ACTIVE_READ.get();
        return open != null && joins(open, workspaceId) ? open.lookups() : new Lookups();
    }

    // The holder is static, so a read joins only the scope this instance opened for the same workspace.
    private boolean joins(@Nullable OneRead open, long workspaceId) {
        return open != null && equals(open.owner()) && open.workspaceId() == workspaceId;
    }

    /**
     * The lookups of one authorization read. The same row set asks the same questions many times: every result on a
     * work item checks its source, every copy of a person resolves the same account. Each answer is read once per
     * read and dropped with it, so no later read can see a stale answer.
     */
    private final class Lookups implements ResultWorkRefusals.Reads {
        private final Map<Long, Optional<ItemRef>> items = new HashMap<>();
        private final Map<RepositoryKey, List<Long>> repositoryItems = new HashMap<>();
        private final Map<SourceKey, Boolean> sources = new HashMap<>();
        // Suppression does not depend on the purpose or the audience, so every source check of an item shares it.
        private final Map<Long, Boolean> suppressedSources = new HashMap<>();
        private final Set<Long> suppressionOffered = new HashSet<>();
        private final Map<SourceKey, BooleanSupplier> ownerChecks = new HashMap<>();
        private final Set<SourceKey> ownerOffered = new HashSet<>();
        private final Map<PartKey, Boolean> partlyWithheld = new HashMap<>();
        private final Map<Long, Boolean> partlyErased = new HashMap<>();
        private final Map<Long, Optional<People.AccountView>> accounts = new HashMap<>();
        private final Map<Long, Boolean> suppressedAccounts = new HashMap<>();
        private final Map<UUID, Boolean> suppressedJobs = new HashMap<>();
        private final Map<UUID, Boolean> erasedHistory = new HashMap<>();
        private final Map<PersonKey, Boolean> suppressedPeople = new HashMap<>();
        private final Map<PersonKey, Optional<Optional<Long>>> owners = new HashMap<>();
        private final Map<PersonKey, List<People.AccountView>> accountsElsewhere = new HashMap<>();
        private final Map<UUID, HistoryCustody> receipts = new HashMap<>();
        private final Map<UUID, Boolean> runCustody = new HashMap<>();
        // The sources that each practice version declares; empty when its definition cannot be read.
        private final Map<Long, Optional<Set<SourceKind>>> declaredSources = new HashMap<>();
        // Registered by prefetchChecks and read in one batch, as the items below are.
        private final Set<Long> pendingVersions = new LinkedHashSet<>();
        private @Nullable List<PersonIdentityResolver.Provider> providers;
        // Filled by prefetch for a read of many rows; a row it has not seen reads its own, as a single check does.
        private final Set<UUID> prefetchedReviews = new HashSet<>();
        private final Map<ReviewItem.Id, ReviewItem> producers = new HashMap<>();
        private final Set<UUID> prefetchedResults = new HashSet<>();
        private final Map<ReviewItem.Id, Optional<HistoryCustody>> storedCustody = new HashMap<>();
        private final Map<UUID, List<Problem>> children = new HashMap<>();
        // Registered by prefetchChecks and read in one batch at the first check that asks for one of them, so a read
        // whose checks never reach an item or a job reads none.
        private final Set<Long> pendingItems = new LinkedHashSet<>();
        private final Set<UUID> pendingJobs = new LinkedHashSet<>();
        private long pendingWorkspace;

        /**
         * Loads the assignments and problems of the rows in {@code owned} this read has not seen, in chunked collection
         * queries, so the checks below read them from memory.
         */
        void prefetch(long workspaceId, List<ResultFacts> owned) {
            var reviews = owned.stream()
                    .map(ResultFacts::reviewId)
                    .distinct()
                    .filter(prefetchedReviews::add)
                    .toList();
            for (var chunk : chunks(reviews))
                assignments
                        .findByWorkspaceIdAndReviewIdIn(workspaceId, chunk)
                        .forEach(m ->
                                producers.put(new ReviewItem.Id(m.getReviewId(), m.getPracticeId(), m.getItemId()), m));
            var ids = owned.stream()
                    .map(ResultFacts::id)
                    .distinct()
                    .filter(prefetchedResults::add)
                    .toList();
            for (var chunk : chunks(owned.stream()
                    .flatMap(result -> retained(result).stream())
                    .filter(m -> !storedCustody.containsKey(ReviewItemCustody.id(m)))
                    .distinct()
                    .toList())) readCustody(workspaceId, chunk);
            for (var chunk : chunks(ids)) {
                // Every row may reach its problems: a processing read checks the source kinds they cite at any
                // evidence version.
                problems.findByWorkspaceIdAndResultIdInOrderByResultIdAscPositionAsc(workspaceId, chunk)
                        .forEach(
                                problem -> children.computeIfAbsent(problem.getResultId(), ignored -> new ArrayList<>())
                                        .add(problem));
            }
        }

        /**
         * Registers what the checks of {@code owned} and their {@code custody} may ask and this read has not seen: the
         * rows' work items, those items' parents, and whether each capture job is suppressed. The first check that asks
         * for one reads all of its kind in chunked collection queries. An item that a read does not return is kept as
         * absent, as its single lookup finds it.
         */
        void prefetchChecks(long workspaceId, List<ResultFacts> owned, Collection<HistoryCustody> custody) {
            pendingWorkspace = workspaceId;
            owned.stream()
                    .map(ResultFacts::practiceVersionId)
                    .filter(Objects::nonNull)
                    .filter(id -> !declaredSources.containsKey(id))
                    .forEach(pendingVersions::add);
            owned.stream()
                    .map(ResultFacts::itemId)
                    .filter(id -> !items.containsKey(id))
                    .forEach(pendingItems::add);
            custody.forEach(facts -> facts.sourceJobIds().stream()
                    .filter(job -> !suppressedJobs.containsKey(job))
                    .forEach(pendingJobs::add));
            // A row recorded before the current result model is checked by its review as a job.
            owned.stream()
                    .filter(ResultFacts::migratedHistory)
                    .map(ResultFacts::reviewId)
                    .filter(job -> !suppressedJobs.containsKey(job))
                    .forEach(pendingJobs::add);
        }

        /** Reads the practice versions that prefetchChecks registered in the same batch as this one. */
        @Override
        public Optional<Set<SourceKind>> declaredSources(ResultFacts result) {
            var version = result.practiceVersionId();
            if (version == null) return Optional.empty();
            if (!declaredSources.containsKey(version)) {
                var unread = new LinkedHashSet<Long>();
                unread.add(version);
                if (result.workspaceId() == pendingWorkspace) unread.addAll(pendingVersions);
                pendingVersions.removeAll(unread);
                unread.forEach(id -> declaredSources.put(id, Optional.empty()));
                for (var chunk : chunks(List.copyOf(unread)))
                    declaredSources.putAll(refusals.declaredSources(result.workspaceId(), chunk));
            }
            return Objects.requireNonNull(declaredSources.get(version));
        }

        private void readPendingItems(long workspaceId) {
            if (workspaceId != pendingWorkspace || pendingItems.isEmpty()) return;
            var unread = List.copyOf(pendingItems);
            pendingItems.clear();
            var parents = new ArrayList<Long>();
            for (var chunk : chunks(unread)) {
                var found = ResultSourceAuthorization.this.items.findAll(workspaceId, chunk);
                for (var id : chunk) {
                    var item = Optional.ofNullable(found.get(id));
                    items.put(id, item);
                    item.map(ItemRef::parentId).ifPresent(parents::add);
                }
            }
            parents.stream().filter(id -> !items.containsKey(id)).forEach(pendingItems::add);
        }

        private void readPendingJobs() {
            if (pendingJobs.isEmpty()) return;
            var unread = List.copyOf(pendingJobs);
            pendingJobs.clear();
            for (var chunk : chunks(unread)) {
                var suppressed = removals.held(Removals.Held.REVIEW_JOB, chunk);
                chunk.forEach(job -> suppressedJobs.put(job, suppressed.contains(job)));
            }
        }

        // A runtime capture records accounts and source dependencies instead of a sandbox job and provider copies.
        // Never let an assignment without a matching, live receipt supply proof for a result.
        void readRunCustody(long workspaceId, List<ResultFacts> rows) {
            var ids = rows.stream()
                    .filter(r -> !r.migratedHistory() && !runCustody.containsKey(r.id()))
                    .filter(r -> producer(r)
                                    .filter(m -> produced(r, m) && m.getJobId() == null)
                                    .isPresent()
                            && retainedCustody(r).isEmpty())
                    .map(ResultFacts::id)
                    .distinct()
                    .toList();
            for (var chunk : chunks(ids)) {
                var grants = runtime.accounts(workspaceId, chunk);
                for (var id : chunk) {
                    var copy = grants.get(id);
                    runCustody.put(
                            id,
                            copy != null
                                    && copy.stream()
                                            .allMatch(person -> account(person)
                                                            .filter(a -> !a.erased())
                                                            .isPresent()
                                                    && !accountSuppressed(person)));
                }
            }
        }

        boolean permitsRun(ResultFacts result) {
            if (!runCustody.containsKey(result.id())) readRunCustody(result.workspaceId(), List.of(result));
            return runCustody.getOrDefault(result.id(), false);
        }

        /** The job whose receipt decides {@link #custody} of {@code result}, absent when the result keeps its own. */
        @Nullable
        UUID receiptJob(ResultFacts result) {
            return retainedCustody(result).isEmpty() ? producingJob(result) : null;
        }

        @Nullable
        UUID producingJob(ResultFacts result) {
            return producer(result)
                    .filter(m -> produced(result, m)
                            || (result.migratedHistory()
                                    && m.getState() == ReviewItemState.WITHHELD
                                    && ReviewItem.LEGACY_AMBIGUOUS_RESULTS.equals(m.getReason())))
                    .map(m -> m.getJobId())
                    .orElse(null);
        }

        List<HistoryCustody> retainedCustody(ResultFacts result) {
            var members = retained(result);
            readCustody(
                    result.workspaceId(),
                    members.stream()
                            .filter(m -> !storedCustody.containsKey(ReviewItemCustody.id(m)))
                            .toList());
            return HistoryCustody.eachOnce(members.stream()
                    .map(m -> storedCustody.get(ReviewItemCustody.id(m)))
                    .flatMap(Optional::stream)
                    .toList());
        }

        /** Reads the custody of these members in one statement; a member without one records an empty value. */
        private void readCustody(long workspaceId, List<ReviewItem> members) {
            if (members.isEmpty()) return;
            var read = custodies.custodies(workspaceId, members);
            for (var m : members)
                storedCustody.put(ReviewItemCustody.id(m), Optional.ofNullable(read.get(ReviewItemCustody.id(m))));
        }

        Optional<ReviewItem> producer(ResultFacts result) {
            if (!prefetchedReviews.contains(result.reviewId()))
                return assignments.findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                        result.workspaceId(), result.reviewId(), result.practiceId(), result.itemId());
            return Optional.ofNullable(
                    producers.get(new ReviewItem.Id(result.reviewId(), result.practiceId(), result.itemId())));
        }

        List<ReviewItem> retained(ResultFacts result) {
            return producer(result).filter(m -> produced(result, m)).stream().toList();
        }

        @Override
        public List<Problem> problems(ResultFacts result) {
            if (!prefetchedResults.contains(result.id()))
                return problems.findByWorkspaceIdAndResultIdOrderByPositionAsc(result.workspaceId(), result.id());
            return children.getOrDefault(result.id(), List.of());
        }

        /** The live repository items of the workspace for a provider repository: one, unless it was removed or doubled. */
        List<Long> repositoryItems(long workspaceId, long repositoryId) {
            return repositoryItems.computeIfAbsent(
                    new RepositoryKey(workspaceId, repositoryId),
                    key -> itemRows.activeRepositoryIds(key.workspaceId(), key.repositoryId()));
        }

        @Override
        public Optional<ItemRef> item(long workspaceId, long itemId) {
            if (!items.containsKey(itemId) && pendingItems.contains(itemId)) readPendingItems(workspaceId);
            return items.computeIfAbsent(itemId, id -> ResultSourceAuthorization.this.items.find(workspaceId, id));
        }

        @Override
        public Optional<People.AccountView> account(long accountId) {
            return accounts.computeIfAbsent(accountId, ResultSourceAuthorization.this.accounts::find);
        }

        boolean sourceSuppressed(ItemRef item) {
            if (item.sourceId() == null) return false;
            if (!suppressedSources.containsKey(item.itemId())) readSuppressedSources(item.workspaceId(), item.kind());
            return suppressedSources.computeIfAbsent(
                    item.itemId(),
                    ignored -> !refusals.suppressedItems(item.workspaceId(), item.kind(), List.of(item))
                            .isEmpty());
        }

        /**
         * Whether the read's items of {@code kind} are suppressed, asked for all of them at once. Each item is offered
         * once, so an item that a later check reaches joins the next such read.
         */
        private void readSuppressedSources(long workspaceId, ItemKind kind) {
            var known = knownItems(workspaceId).stream()
                    .filter(ref -> ref.kind().equals(kind) && ref.sourceId() != null)
                    .filter(ref -> suppressionOffered.add(ref.itemId()))
                    .toList();
            if (known.isEmpty()) return;
            var suppressed = refusals.suppressedItems(workspaceId, kind, known);
            known.forEach(ref -> suppressedSources.put(ref.itemId(), suppressed.contains(ref.itemId())));
        }

        /** Prepare the owner's checks together and run only the one this result reaches. */
        @Nullable
        BooleanSupplier ownerCheck(
                ItemSourceAccess owner, ItemRef item, SourceUsePurpose purpose, SourceReadAudience audience) {
            var key = new SourceKey(item.itemId(), purpose, audience);
            if (!ownerOffered.contains(key)) {
                var known = knownItems(item.workspaceId()).stream()
                        .filter(ref -> owner.kinds().contains(ref.kind()))
                        .filter(ref -> ownerOffered.add(new SourceKey(ref.itemId(), purpose, audience)))
                        .toList();
                if (!known.isEmpty())
                    owner.prepareChecks(known, purpose, audience)
                            .forEach((ref, check) ->
                                    ownerChecks.put(new SourceKey(ref.itemId(), purpose, audience), check));
            }
            return ownerChecks.get(key);
        }

        /** Asks the owner about all of its items of the read at once; {@code item} is one that this read looked up. */
        @Override
        public boolean partlyWithheld(ItemSourceAccess owner, ItemRef item, SourceReadAudience audience) {
            var key = new PartKey(item.itemId(), audience);
            if (!partlyWithheld.containsKey(key)) {
                var unread = knownItems(item.workspaceId()).stream()
                        .filter(ref -> owner.kinds().contains(ref.kind()))
                        .filter(ref -> !partlyWithheld.containsKey(new PartKey(ref.itemId(), audience)))
                        .toList();
                var withheld = owner.partlyWithheld(unread, audience);
                unread.forEach(ref -> partlyWithheld.put(new PartKey(ref.itemId(), audience), withheld.contains(ref)));
            }
            return Objects.requireNonNull(partlyWithheld.get(key));
        }

        /** Asked for all of the owner's items at once, as {@link #partlyWithheld} is. */
        @Override
        public boolean partlyErased(ItemSourceAccess owner, ItemRef item) {
            if (!partlyErased.containsKey(item.itemId())) {
                var unread = knownItems(item.workspaceId()).stream()
                        .filter(ref -> owner.kinds().contains(ref.kind()))
                        .filter(ref -> !partlyErased.containsKey(ref.itemId()))
                        .toList();
                var erased = owner.partlyErased(unread);
                unread.forEach(ref -> partlyErased.put(ref.itemId(), erased.contains(ref)));
            }
            return Objects.requireNonNull(partlyErased.get(item.itemId()));
        }

        /** Every item the read has registered or looked up, and their parents, as stored in the workspace. */
        private List<ItemRef> knownItems(long workspaceId) {
            while (workspaceId == pendingWorkspace && !pendingItems.isEmpty()) readPendingItems(workspaceId);
            return items.values().stream()
                    .flatMap(Optional::stream)
                    .filter(ref -> ref.workspaceId() == workspaceId)
                    .toList();
        }

        @Override
        public boolean accountSuppressed(long accountId) {
            return suppressedAccounts.computeIfAbsent(
                    accountId, key -> removals.removedAccounts(Set.of(key)).contains(key));
        }

        /**
         * Reads, after the rows' custody, which history rows an active erasure froze for deletion, and then which rows
         * are gone: an erasure that completed between the two reads cleared its selection (#5649).
         */
        void prefetchErasedHistory(long workspaceId, List<ResultFacts> history) {
            var ids = history.stream()
                    .map(ResultFacts::id)
                    .filter(id -> !erasedHistory.containsKey(id))
                    .distinct()
                    .toList();
            if (ids.isEmpty()) return;
            var frozen = removals.held(Removals.Held.RESULT, ids);
            var live = ids.stream().filter(id -> !frozen.contains(id)).toList();
            var stored = new HashSet<UUID>();
            for (var chunk : chunks(live)) stored.addAll(results.findStoredIds(workspaceId, chunk));
            for (var id : ids) erasedHistory.put(id, frozen.contains(id) || !stored.contains(id));
        }

        /** Whether an erasure froze or already deleted the history row; read alone for a row no batch saw. */
        boolean erasedHistory(ResultFacts result) {
            prefetchErasedHistory(result.workspaceId(), List.of(result));
            return Boolean.TRUE.equals(erasedHistory.get(result.id()));
        }

        boolean jobSuppressed(UUID job) {
            if (!suppressedJobs.containsKey(job) && pendingJobs.contains(job)) readPendingJobs();
            return suppressedJobs.computeIfAbsent(
                    job,
                    id -> removals.held(Removals.Held.REVIEW_JOB, Set.of(id)).contains(id));
        }

        boolean personSuppressed(PersonKey person) {
            return suppressedPeople.computeIfAbsent(
                    person, key -> removals.isRemoved(key.providerId(), key.subject(), key.teamId()));
        }

        /** Whom a copy names on this server; empty when no provider, or more than one, has the copy's origin. */
        Optional<PersonKey> person(PersonCopyIdentity copy) {
            var matches = providers().stream()
                    .filter(p -> p.type().equals(copy.providerType())
                            && p.serverUrl().equals(copy.providerOrigin()))
                    .toList();
            return matches.size() == 1
                    ? Optional.of(new PersonKey(matches.getFirst().id(), copy.subject(), copy.teamId()))
                    : Optional.empty();
        }

        @Override
        public Optional<Optional<Long>> accountOf(PersonCopyIdentity copy) {
            return person(copy).filter(person -> !personSuppressed(person)).flatMap(this::owner);
        }

        /** The person's account, none for an unlinked person, or empty when the resolver cannot attribute them. */
        Optional<Optional<Long>> owner(PersonKey person) {
            return owners.computeIfAbsent(person, key -> {
                try {
                    return Optional.of(
                            people.accountFor(new PersonIdentity(key.providerId(), key.subject(), key.teamId())));
                } catch (ResponseStatusException unattributable) {
                    return Optional.empty();
                }
            });
        }

        /** The person's other accounts in the same team at another address: only their AI choice counts here. */
        List<People.AccountView> accountsAtOtherAddresses(PersonKey person) {
            return accountsElsewhere.computeIfAbsent(
                    person,
                    key -> people
                            .accountsAtOtherAddresses(new PersonIdentity(key.providerId(), key.subject(), key.teamId()))
                            .stream()
                            .flatMap(id -> account(id).stream())
                            .toList());
        }

        List<PersonIdentityResolver.Provider> providers() {
            var known = providers;
            if (known == null) {
                known = people.providers();
                providers = known;
            }
            return known;
        }
    }

    /** A bounded number of ids per collection query, well below the driver's bind-parameter limit. */
    private static final int PREFETCH_CHUNK = 1000;

    static <T> List<List<T>> chunks(List<T> values) {
        List<List<T>> chunks = new ArrayList<>();
        for (int from = 0; from < values.size(); from += PREFETCH_CHUNK)
            chunks.add(values.subList(from, Math.min(values.size(), from + PREFETCH_CHUNK)));
        return chunks;
    }

    // The audience is part of the answer, so a human read never reuses a processing answer or the reverse.
    private record SourceKey(long itemId, SourceUsePurpose purpose, SourceReadAudience audience) {}

    private record PartKey(long itemId, SourceReadAudience audience) {}

    private record RepositoryKey(long workspaceId, long repositoryId) {}

    private record PersonKey(
            long providerId, String subject, @Nullable String teamId) {}

    /** @param developers the people whom the reader's text is about */
    private boolean custodyAuthorized(
            long workspaceId,
            Set<Long> developers,
            HistoryCustody facts,
            SourceUsePurpose purpose,
            SourceReadAudience audience,
            Lookups lookups) {
        if (facts.refused()) return false;
        if (facts.sourceJobIds().stream().anyMatch(lookups::jobSuppressed)) return false;
        for (var copy : facts.copiedIdentities()) {
            var found = lookups.person(copy);
            if (found.isEmpty()) return false;
            var person = found.orElseThrow();
            if (lookups.personSuppressed(person)) return false;
            // Capture admits a contributor without an account, so only a linked owner adds controls.
            // The exact closure includes disabled links, which the enabled-link query cannot see.
            var owner = lookups.owner(person);
            if (owner.isEmpty()) return false;
            var accountId = owner.orElseThrow();
            if (accountId.isPresent()) {
                var account = lookups.account(accountId.orElseThrow());
                if (account.isEmpty()) return false;
                var copied = account.orElseThrow();
                if (copied.status() == Account.Status.DELETING
                        || copied.status() == Account.Status.DELETED
                        || lookups.accountSuppressed(copied.id())) return false;
                // The developer's own account is asked for every result. Only the identity in this copy leads to their
                // account at another address of the team, and there only the AI choice counts.
                if (developers.contains(copied.id())
                        && lookups.accountsAtOtherAddresses(person).stream()
                                .anyMatch(other -> ResultWorkRefusals.refusesAi(audience, other.aiChoice())))
                    return false;
            }
        }
        for (var repositoryId : facts.repositoryIds()) {
            var repositories = lookups.repositoryItems(workspaceId, repositoryId);
            if (repositories.size() != 1) return false;
            long repositoryItem = repositories.getFirst();
            var repository = lookups.item(workspaceId, repositoryItem)
                    .orElseThrow(() -> new EntityNotFoundException("Item", Long.toString(repositoryItem)));
            if (!source(repository, purpose, audience, lookups)) return false;
        }
        return true;
    }

    /** Migrated words are readable history, never a certificate of complete copy custody. */
    @Transactional(readOnly = true)
    public boolean permitsHistory(long workspaceId, UUID resultId, SourceUsePurpose purpose) {
        if (!ResultProofAccess.readsHistory(purpose)) return false;
        var lookups = lookups(workspaceId);
        return results.findByIdAndWorkspaceId(resultId, workspaceId)
                .map(Result::facts)
                .map(result -> {
                    var facts = custody(result, lookups);
                    return ResultProofAccess.readsAsHistory(result, purpose)
                            ? historyAuthorized(result, facts, purpose, SourceReadAudience.PROCESSING, lookups)
                            : authorized(result, facts, purpose, SourceReadAudience.PROCESSING, lookups);
                })
                .orElse(false);
    }

    private boolean historyAuthorized(
            ResultFacts result,
            HistoryCustody facts,
            SourceUsePurpose purpose,
            SourceReadAudience audience,
            Lookups lookups) {
        if (lookups.jobSuppressed(result.reviewId())) return false;
        // A partial erasure deletes the review items that name copied people before their results (#5223): a result it
        // froze stays closed until the erasure completes, and one it deleted since the rows were read is not served.
        if (lookups.erasedHistory(result)) return false;
        if (!ResultWorkRefusals.developerPermits(result, audience, lookups)) return false;
        return visibleSource(result, purpose, audience, lookups)
                && !refusals.readsWithheldPart(result, result.sourceKinds(), facts, audience, lookups)
                && custodyAuthorized(
                        result.workspaceId(), ResultWorkRefusals.developers(result), facts, purpose, audience, lookups);
    }

    private boolean sourceAuthorized(
            ResultFacts result,
            HistoryCustody facts,
            SourceUsePurpose purpose,
            SourceReadAudience audience,
            Lookups lookups) {
        if (!visibleSource(result, purpose, audience, lookups)) return false;
        // Null when a cited or consulted source is not named, which withholds the result.
        var own = result.sourceKinds();
        if (own == null || refusals.readsWithheldPart(result, own, facts, audience, lookups)) return false;
        try {
            for (var kind : own) if (!sources.isSourceUsePermitted(new SourceKind(kind), purpose)) return false;
            for (var problem : lookups.problems(result))
                for (var citation : problem.getCitations())
                    if (!citation.path("sourceKind").isString()
                            || !sources.isSourceUsePermitted(
                                    new SourceKind(citation.path("sourceKind").asString()), purpose)) return false;
        } catch (IllegalArgumentException unavailable) {
            return false;
        }
        return true;
    }

    private boolean visibleSource(
            ResultFacts result, SourceUsePurpose purpose, SourceReadAudience audience, Lookups lookups) {
        var item = lookups.item(result.workspaceId(), result.itemId());
        return item.isPresent() && source(item.orElseThrow(), purpose, audience, lookups);
    }

    /**
     * Whether {@code purpose} may use the work item's source, by the source fence of {@link #permitsAll}: for work
     * that has no result yet, such as a review in flight, whose custody and citations nothing has recorded.
     */
    @Transactional(readOnly = true)
    public boolean permitsItem(long workspaceId, long itemId, SourceUsePurpose purpose) {
        var lookups = lookups(workspaceId);
        var item = lookups.item(workspaceId, itemId);
        return item.isPresent() && source(item.orElseThrow(), purpose, SourceReadAudience.PROCESSING, lookups);
    }

    /**
     * The jobs among {@code jobs}, each of the review {@code reviewId} of {@code itemId}, whose stored text
     * {@code purpose} may read. The fences are those of {@link #permitsAll}, for text that names neither its sources nor
     * the person it is about, such as the output of a step. So it counts as text that read the change, and as text about
     * each person whose practices the review took up. Each job has its own record of what it copied.
     */
    @Transactional(readOnly = true)
    public Set<UUID> permitsJobs(
            long workspaceId, UUID reviewId, long itemId, Collection<UUID> jobs, SourceUsePurpose purpose) {
        if (jobs.isEmpty()) return Set.of();
        var audience = SourceReadAudience.PROCESSING;
        var lookups = lookups(workspaceId);
        var found = lookups.item(workspaceId, itemId);
        if (found.isEmpty() || !source(found.orElseThrow(), purpose, audience, lookups)) return Set.of();
        var item = found.orElseThrow();
        var developers = Set.copyOf(assignments.people(workspaceId, reviewId));
        if (!developers.stream().allMatch(id -> ResultWorkRefusals.accountPermits(id, audience, lookups)))
            return Set.of();
        var records = custody.findEach(workspaceId, jobs);
        return jobs.stream()
                .filter(job -> {
                    var facts = records.get(job);
                    return facts != null
                            && facts.complete()
                            && !refusals.withholdsPart(item, facts, audience, lookups)
                            && custodyAuthorized(workspaceId, developers, facts, purpose, audience, lookups);
                })
                .collect(Collectors.toUnmodifiableSet());
    }

    @Transactional(readOnly = true)
    public boolean permits(long workspaceId, UUID resultId, SourceUsePurpose purpose) {
        var lookups = lookups(workspaceId);
        return results.findByIdAndWorkspaceId(resultId, workspaceId)
                .map(Result::facts)
                .map(result ->
                        authorized(result, custody(result, lookups), purpose, SourceReadAudience.PROCESSING, lookups))
                .orElse(false);
    }

    private boolean source(ItemRef item, SourceUsePurpose purpose, SourceReadAudience audience, Lookups lookups) {
        var key = new SourceKey(item.itemId(), purpose, audience);
        var known = lookups.sources.get(key);
        if (known != null) return known;
        boolean permitted = sourcePermits(item, purpose, audience, lookups);
        lookups.sources.put(key, permitted);
        return permitted;
    }

    private boolean sourcePermits(
            ItemRef item, SourceUsePurpose purpose, SourceReadAudience audience, Lookups lookups) {
        if (lookups.sourceSuppressed(item)) return false;
        var found = refusals.owner(item);
        if (found.isEmpty()) return false;
        var owner = found.orElseThrow();
        if (!owner.checksParents() && item.parentId() != null) {
            var parent = lookups.item(item.workspaceId(), item.parentId());
            if (parent.isEmpty() || !source(parent.orElseThrow(), purpose, audience, lookups)) return false;
        }
        var batched = lookups.ownerCheck(owner, item, purpose, audience);
        if (batched != null) return batched.getAsBoolean();
        // Processing keeps the one check every AI reader uses; only the human read asks the typed one.
        return audience == SourceReadAudience.PROCESSING
                ? owner.permits(item, purpose)
                : owner.permits(item, purpose, audience);
    }
}
