package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Answer.Done;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Answer.Reason;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The feedback plan of an item: its news, its updates, its entries, and what a personal session tells from it. Each step is one
 * transaction under the lock of the item's number ({@link PlanLock}). A caller that is already in a transaction joins
 * it, so updates and their plan entries are written in one step. {@link ItemSends} has the sends to the work.
 *
 * <p>The session runtime holds the reference of each step: {@code runtime/src/mentoring/sessions/together/protocol.ts}.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ItemPlans {
    private final PlanLock locks;
    private final ItemNumberRepository numbers;
    private final ItemNewsRepository newsRows;
    private final PlanProblemRepository problemRows;
    private final PlanEntryRepository entryRows;
    private final EndedSessionRepository endedRows;
    private final QuietTimes quietTimes;
    private final Clock clock;

    /**
     * One update of a completed review. A problem that is not seen at this revision is repaired.
     *
     * @param serious severity MAJOR or CRITICAL
     * @param where where the review saw it; null keeps what an earlier review said
     * @param names the names in the finding; null keeps what an earlier review said
     */
    public record ProblemUpdate(
            UUID problem,
            List<String> people,
            boolean seen,
            boolean personal,
            boolean serious,
            @Nullable List<Where> where,
            @Nullable List<String> names) {
        /**
         * A problem that a review saw for one person.
         *
         * @param statement the words of the review; null when they are gone
         * @param quotes the places of its quotes from a file
         */
        public static ProblemUpdate found(
                UUID problem,
                String person,
                boolean personal,
                boolean serious,
                @Nullable String statement,
                List<Where> quotes) {
            AboutText.Found found = AboutText.placeOf(statement == null ? "" : statement, quotes);
            return new ProblemUpdate(problem, List.of(person), true, personal, serious, found.where(), found.names());
        }

        /** A problem that a review no longer saw. */
        public static ProblemUpdate gone(UUID problem) {
            return new ProblemUpdate(problem, List.of(), false, false, false, null, null);
        }
    }

    private static final String WAITING_CHANGED = "which points wait has changed";

    /** What another look at the same revision did to a update. */
    public enum Look {
        CONFIRMED,
        CHANGED,
        WITHDRAWN,
    }

    public record Taken(List<EntryKey> takeBack) {}

    public record Held(EntryKey key, @Nullable String hold) {}

    public record Delivery(
            long item, EntryKey key, @Nullable UUID finding, String receipt, Instant deliveredAt) {
        private static Delivery of(PlanEntry row) {
            return new Delivery(
                    row.getId().itemId(),
                    row.key(),
                    row.getFindingId(),
                    Objects.requireNonNull(row.getReceipt()),
                    Objects.requireNonNull(row.getDeliveredAt()));
        }
    }

    @Transactional(readOnly = true)
    public List<Delivery> delivered(long workspaceId, long accountId) {
        locks.bind(workspaceId);
        return entryRows.delivered(workspaceId, accountId, Entry.State.SAID).stream()
                .map(Delivery::of)
                .toList();
    }

    /** Return the previous opening dates. A correction that arrived during the read stays new. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Map<UUID, Instant> openPage(long workspaceId, long accountId, Set<Delivery> shown) {
        if (shown.isEmpty()) return Map.of();
        locks.bind(workspaceId);
        numbers.lockInIdOrder(
                workspaceId, shown.stream().map(Delivery::item).distinct().toArray(Long[]::new));
        var previous = new HashMap<UUID, Instant>();
        var unread = new ArrayList<PlanEntry.Id>();
        for (var row : entryRows.delivered(workspaceId, accountId, Entry.State.SAID)) {
            var finding = row.getFindingId();
            if (finding == null || !shown.contains(Delivery.of(row))) continue;
            var at = row.getPageReadAt();
            if (at == null) unread.add(row.getId());
            else previous.put(finding, at);
        }
        if (!unread.isEmpty()) entryRows.opened(workspaceId, accountId, unread, clock.instant());
        return previous;
    }

    /** A new revision. It stops every send that was decided before it. */
    @Transactional
    public long push(long workspaceId, long itemId, String id, String revision) {
        PlanLock.Step step = locks.lock(workspaceId, itemId);
        if (step.arrived(id) != null) {
            return step.n();
        }
        step.head.revision(revision);
        return step.arrive(id, "revision", List.of(Touch.REVISION), Stops.ALWAYS, null);
    }

    /** A reply of a person in a thread. It is one more voice. */
    @Transactional
    public long reply(long workspaceId, long itemId, String id, String thread) {
        return locks.lock(workspaceId, itemId).arrive(id, "reply", List.of(Touch.thread(thread)), Stops.ONCE, null);
    }

    @Transactional
    public long reviewStarted(long workspaceId, long itemId, String id) {
        return locks.lock(workspaceId, itemId).arrive(id, PlanLock.STARTED_REVIEW, List.of(), Stops.NEVER, null);
    }

    /** A review ended. Its updates are in the plan already, because each run gives them when it closes. */
    @Transactional
    public long reviewEnded(long workspaceId, long itemId, String id) {
        return locks.lock(workspaceId, itemId).arrive(id, PlanLock.ENDED_REVIEW, List.of(), Stops.NEVER, null);
    }

    /** A person asked for a review in a comment, and it ended. The shared session decides whether and how it answers. */
    @Transactional
    public long asked(long workspaceId, long itemId, String id, String thread, String what) {
        return locks.lock(workspaceId, itemId).arrive(id, what, List.of(Touch.thread(thread)), Stops.ONCE, null);
    }

    /**
     * Holds the plan until the transaction ends, so nobody else answers or sends meanwhile.
     *
     * @return the number of the item, which only this transaction can raise meanwhile
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public long hold(long workspaceId, long itemId) {
        return locks.lock(workspaceId, itemId).n();
    }

    /** Whether the item has this piece of news. */
    @Transactional(readOnly = true)
    public boolean has(long workspaceId, long itemId, String id) {
        locks.bind(workspaceId);
        return newsRows.numberOf(workspaceId, itemId, id).isPresent();
    }

    /**
     * The updates of a review. A new problem gets a planned entry for each person and place. A known problem keeps
     * its entries: what was said is not said again.
     */
    @Transactional
    public long reviewCompleted(
            long workspaceId, long itemId, String id, String revision, List<ProblemUpdate> updates) {
        PlanLock.Step step = locks.lock(workspaceId, itemId);
        if (step.arrived(id) != null) {
            return step.n();
        }
        if (step.head.getRevision().isEmpty()) {
            // The item was reviewed before its first push arrived here.
            step.head.revision(revision);
        }
        List<String> touches = new ArrayList<>();
        for (ProblemUpdate update : updates) {
            PlanProblem known = step.problems.get(update.problem());
            if (known != null) {
                known.located(update.where(), update.names());
            }
            Problem.State state = update.seen() ? Problem.State.OPEN : Problem.State.REPAIRED;
            if (known == null) {
                if (update.seen()) {
                    PlanProblem problem = problemRows.save(new PlanProblem(
                            workspaceId, itemId, update.problem(), revision, update.personal(), update.serious()));
                    problem.located(update.where(), update.names());
                    step.problems.put(update.problem(), problem);
                    step.plan(problem, update.people());
                }
            } else if (known.getState() != state && known.getState() != Problem.State.WITHDRAWN) {
                known.changed(state, revision);
                touches.add(Touch.problem(known.problemId()));
                step.changed(known);
            }
        }
        return step.arrive(
                id, PlanLock.COMPLETED_REVIEW, touches, touches.isEmpty() ? Stops.NEVER : Stops.ALWAYS, null);
    }

    @Transactional(readOnly = true)
    public List<String> present(long workspaceId, long itemId) {
        locks.bind(workspaceId);
        return entryRows.present(workspaceId, itemId, Place.WORK);
    }

    /** The provider confirmed deletion. Keep the receipt as history without offering a second post. */
    @Transactional
    public void removed(long workspaceId, long itemId, List<String> references) {
        if (references.isEmpty()) return;
        var step = locks.lockExisting(workspaceId, itemId).orElse(null);
        if (step == null) return;
        for (String reference : Set.copyOf(references)) {
            var affected = step.entries.values().stream()
                    .filter(entry ->
                            entry.place() == Place.WORK && !entry.isTookBack() && reference.equals(entry.getReceipt()))
                    .toList();
            if (affected.isEmpty()) continue;
            var touches = affected.stream()
                    .map(entry -> Touch.problem(entry.problemId()))
                    .distinct()
                    .toList();
            step.arrive("removed:" + reference, "comment removed", touches, Stops.ALWAYS, null);
            for (var entry : affected) {
                entry.tookBack();
                entry.owes(false);
            }
        }
    }

    /** A mark concerns only the messages that used these Findings, even if a later Check reports the same problem. */
    @Transactional
    public void reconsider(long workspaceId, long itemId, UUID markId, boolean removed, Set<UUID> findings) {
        var step = locks.lockExisting(workspaceId, itemId).orElse(null);
        String id = (removed ? "unmark:" : "mark:") + markId;
        if (step == null || step.arrived(id) != null) return;
        var affected = step.entries.values().stream()
                .filter(entry -> entry.getFindingId() != null && findings.contains(entry.getFindingId()))
                .toList();
        if (affected.isEmpty()) return;
        var touches = affected.stream()
                .map(entry -> Touch.problem(entry.problemId()))
                .distinct()
                .toList();
        step.arrive(id, removed ? "incorrect mark removed" : "check marked incorrect", touches, Stops.ALWAYS, null);
        for (var entry : affected) {
            var problem = step.problems.get(entry.problemId());
            if (problem != null) step.changed(problem, entry);
        }
    }

    /** Another look confirmed, changed or withdrew a Finding. Confirmed is known and stops nothing. */
    @Transactional
    public long checkChanged(long workspaceId, long itemId, String id, UUID problemId, Look look) {
        PlanLock.Step step = locks.lock(workspaceId, itemId);
        PlanProblem problem = step.problems.get(problemId);
        if (step.arrived(id) != null || problem == null || problem.getState() == Problem.State.WITHDRAWN) {
            return step.n();
        }
        if (look == Look.CONFIRMED) {
            return step.arrive(id, "update confirmed", List.of(), Stops.NEVER, null);
        }
        problem.changed(look == Look.WITHDRAWN ? Problem.State.WITHDRAWN : problem.getState());
        long n = step.arrive(
                id,
                "update " + look.name().toLowerCase(Locale.ROOT),
                List.of(Touch.problem(problemId)),
                Stops.ALWAYS,
                null);
        step.changed(problem);
        return n;
    }

    /**
     * A person wants quiet until a time, or no longer ({@code until} null). It
     * holds for every item, so each item with something still to tell them gets the news. Something serious does not
     * wait.
     */
    @Transactional
    public void quiet(long workspaceId, String id, @Nullable String by, long person, @Nullable Instant until) {
        locks.bind(workspaceId);
        quietTimes.change(workspaceId, person, id, until);
        tellItemsOf(workspaceId, person, id, by);
    }

    /** The time of a quiet time has come. One that the person made longer meanwhile stays. */
    @Transactional
    public boolean endQuietTime(Over over, Instant now) {
        locks.bind(over.workspaceId());
        if (!quietTimes.end(over, now)) {
            return false;
        }
        tellItemsOf(over.workspaceId(), over.person(), "quiet-over:" + over.cause(), null);
        return true;
    }

    /** The sessions learn that something changed, and not who asked for what: the person said it in private. */
    private void tellItemsOf(long workspaceId, long person, String id, @Nullable String by) {
        for (long itemId : entryRows.itemsOf(workspaceId, person, List.of(Entry.State.PLANNED, Entry.State.SAYING))) {
            locks.lock(workspaceId, itemId)
                    .arrive(id, WAITING_CHANGED, List.of(Touch.quiet(People.person(person))), Stops.ALWAYS, by);
        }
    }

    /** A quiet time whose day has come. */
    public record Over(long workspaceId, long person, Instant until, String cause) {}

    /** The workspaces where a quiet time is over. */
    List<Long> workspacesWithQuietOver(Instant now) {
        return quietTimes.workspacesWithQuietOver(now);
    }

    /** The quiet times that are over. The clock ends each with {@link #endQuietTime}. */
    @Transactional(readOnly = true)
    public List<Over> quietTimesOver(long workspaceId, Instant now) {
        locks.bind(workspaceId);
        return quietTimes.over(workspaceId, now);
    }

    /** Until when a person wants quiet. Null when they do not. */
    @Transactional(readOnly = true)
    public @Nullable Instant quietUntil(long workspaceId, long person) {
        locks.bind(workspaceId);
        return quietTimes.until(workspaceId, person, clock.instant());
    }

    /**
     * The writer of a place decides that a problem is not told there, and says why, also for a serious one. The
     * problem stays in the person's record.
     *
     * @param because the kind of reason; a serious problem is left out of the work only with one
     */
    @Transactional
    public Answer<Entry> leave(
            long workspaceId, long itemId, String by, EntryKey key, String reason, Entry.@Nullable Because because) {
        PlanLock.Step step = locks.lock(workspaceId, itemId);
        PlanEntry entry = step.entries.get(key);
        if (entry == null) {
            return step.refuse(Reason.UNKNOWN);
        }
        if (!step.writerOf(entry).equals(by)) {
            return step.refuse(Reason.NOT_YOURS);
        }
        if (reason.isBlank() || (because == null && step.staysOnTheWork(entry))) {
            return step.refuse(Reason.NO_REASON);
        }
        if (entry.getState() == Entry.State.CLOSED
                && reason.equals(entry.getReason())
                && because == entry.getBecause()) {
            // The same request again, because its first answer was lost.
            return new Done<>(step.n(), entry.entry());
        }
        if (entry.getState() != Entry.State.PLANNED) {
            return step.refuse(Reason.HELD);
        }
        entry.leave(reason, because);
        step.arrive("leave:" + key.text() + ":" + step.n(), "plan", List.of(Touch.entry(key)), Stops.NEVER, by);
        return new Done<>(step.n(), entry.entry());
    }

    /**
     * A personal session takes private entries before it talks about them. Its standing answer confirms the token. A problem
     * that changed after it was told is taken to correct it.
     *
     * @param asked the person asked about it in this turn, so a second voice is an answer. Without it, a point that
     *     is told on the work is refused, and so is one that waits for the person's quiet time.
     */
    @Transactional
    public Answer<Taken> take(
            long workspaceId, long itemId, String by, String token, List<EntryKey> keys, boolean asked) {
        PlanLock.Step step = locks.lock(workspaceId, itemId);
        List<EntryKey> takeBack = new ArrayList<>();
        for (EntryKey key : keys) {
            PlanEntry entry = step.entries.get(key);
            if (entry == null) {
                return step.refuse(Reason.UNKNOWN);
            }
            if (entry.place() != Place.PRIVATE || !step.writerOf(entry).equals(by)) {
                return step.refuse(Reason.NOT_YOURS);
            }
            if (token.equals(entry.getHeld())) {
                // The same request again gets the same answer: what was told before is taken to correct it.
                if (entry.getReceipt() != null) {
                    takeBack.add(key);
                }
                continue;
            }
            if (entry.getState() == Entry.State.SAID && entry.isOwes()) {
                takeBack.add(key);
            } else if (entry.isElsewhere()) {
                if (!asked) {
                    return step.refuse(Reason.TOLD);
                }
            } else if (entry.getState() != Entry.State.PLANNED) {
                return step.refuse(Reason.HELD);
            } else if (!asked && step.waitsForQuiet(entry)) {
                return step.refuse(Reason.QUIET);
            }
        }
        for (EntryKey key : keys) {
            PlanEntry entry = Objects.requireNonNull(step.entries.get(key));
            if (token.equals(entry.getHeld())) {
                continue;
            }
            entry.saying(token);
            step.arrive(
                    "taken:" + key.text() + ":" + token,
                    "being said privately",
                    List.of(Touch.entry(key)),
                    Stops.NEVER,
                    by);
        }
        return new Done<>(step.n(), new Taken(takeBack));
    }

    record Spoken(long n, @Nullable Instant confirmedAt) {}

    /**
     * Hephaestus's answer stands with this text, or it never came (null). A point that the answer is not about is
     * free again. A second call changes nothing.
     */
    @Transactional
    public Spoken spoken(
            long workspaceId, long itemId, String by, String token, @Nullable String text, @Nullable UUID receipt) {
        PlanLock.Step step = locks.lockExisting(workspaceId, itemId).orElse(null);
        if (step == null) return new Spoken(0, null);
        Instant confirmedAt = null;
        List<Problem> problems =
                step.problems.values().stream().map(PlanProblem::problem).toList();
        for (PlanEntry entry : step.entries.values()) {
            if (!token.equals(entry.getHeld()) || !step.writerOf(entry).equals(by)) {
                continue;
            }
            boolean correction = entry.getReceipt() != null;
            if (text == null) {
                if (correction) {
                    entry.said();
                } else {
                    step.reopen(entry);
                }
                continue;
            }
            PlanProblem problem = step.problems.get(entry.problemId());
            if (!correction
                    && problem != null
                    && AboutText.isAbout(problems, problem.problem(), text, null) == AboutText.About.NO) {
                step.reopen(entry);
                if (entry.getState() == Entry.State.PLANNED) {
                    entry.reason("the answer was not about it");
                }
                continue;
            }
            EntryKey key = entry.key();
            Long taken = step.arrived("taken:" + key.text() + ":" + token);
            entry.said();
            // The token identifies this attempt. Only the app confirms a readable transcript entry.
            step.tell(
                    entry,
                    correction ? Intent.Kind.TAKE_BACK : Intent.Kind.TELL,
                    receipt == null ? "turn:" + token : receipt.toString(),
                    taken == null ? step.n() : taken);
            if (receipt != null
                    && !correction
                    && entry.place() == Place.PRIVATE
                    && entry.getFindingId() != null
                    && !entry.isOwes()
                    && Objects.equals(entry.getAccountId(), Sessions.personOf(workspaceId, by)))
                confirmedAt = entry.getDeliveredAt();
            step.arrive(
                    "spoken:" + token + ":" + key.text(), "said privately", List.of(Touch.entry(key)), Stops.NEVER, by);
        }
        return new Spoken(step.n(), confirmedAt);
    }

    /**
     * The session read the news of the item and decided nothing, and it does not read that news again by itself. Each
     * point that it could still tell says so. This is no decision, so the points stay open. It wakes nobody.
     */
    @Transactional
    public void unfinished(long workspaceId, long itemId, String by, String reason) {
        PlanLock.Step step = locks.lockExisting(workspaceId, itemId).orElse(null);
        if (step == null) return;
        for (PlanEntry entry : step.entries.values()) {
            if (entry.getState() == Entry.State.PLANNED && step.writerOf(entry).equals(by)) {
                entry.reason("Hephaestus did not finish. " + reason);
            }
        }
    }

    /** A session ended or failed for good. What it held is free; what only it could tell is closed with the reason. */
    @Transactional
    public long ended(long workspaceId, long itemId, String session) {
        PlanLock.Step step = locks.lock(workspaceId, itemId);
        if (step.gone.contains(session)) {
            return step.n();
        }
        endedRows.save(new EndedSession(workspaceId, itemId, session));
        List<String> touches = new ArrayList<>();
        for (PlanEntry entry : step.entries.values()) {
            if (entry.place() != Place.PRIVATE || !step.writerOf(entry).equals(session)) {
                continue;
            }
            touches.add(Touch.entry(entry.key()));
            if (entry.getState() == Entry.State.PLANNED || entry.getState() == Entry.State.SAYING) {
                boolean taken = entry.getState() == Entry.State.SAYING;
                entry.close(PlanLock.PERSONAL_SESSION_ENDED);
                if (taken) {
                    step.freeAgain(step.otherPlace(entry));
                }
            }
            entry.owes(false);
        }
        return touches.isEmpty()
                ? step.n()
                : step.arrive("ended:" + session, "session ended", touches, Stops.NEVER, null);
    }

    /** The entries that a session holds. A personal session that restarts asks this and frees what it did not say. */
    @Transactional(readOnly = true)
    public List<Held> held(long workspaceId, long itemId, String by) {
        locks.bind(workspaceId);
        return entryRows.of(workspaceId, itemId).stream()
                .filter(entry -> entry.getState() == Entry.State.SAYING
                        && PlanLock.writerOf(workspaceId, itemId, entry).equals(by))
                .map(entry -> new Held(entry.key(), entry.getHeld()))
                .toList();
    }

    /** The news that a session has not read. A session's own news is not news to it. */
    @Transactional(readOnly = true)
    public List<News> since(long workspaceId, long itemId, String by, long seen) {
        locks.bind(workspaceId);
        return locks.unread(workspaceId, itemId, by, seen);
    }

    /** The open points of the work that wait now, because their person wants quiet. Something serious does not wait. */
    @Transactional(readOnly = true)
    public Set<EntryKey> waiting(long workspaceId, Picture plan) {
        locks.bind(workspaceId);
        Set<UUID> serious = plan.problems().stream()
                .filter(Problem::serious)
                .map(Problem::id)
                .collect(Collectors.toSet());
        Map<String, Boolean> quiet = new HashMap<>();
        return plan.entries().stream()
                .filter(entry ->
                        entry.state() == Entry.State.PLANNED && entry.key().place() == Place.WORK)
                .map(Entry::key)
                .filter(key -> !serious.contains(key.problem()))
                .filter(key -> quiet.computeIfAbsent(key.person(), person -> {
                    Long account = People.account(person);
                    return account != null && quietTimes.until(workspaceId, account, clock.instant()) != null;
                }))
                .collect(Collectors.toSet());
    }

    /** The plan as it is now. It takes no lock: a step that decides reads the plan again under {@link PlanLock}. */
    @Transactional(readOnly = true)
    public Picture picture(long workspaceId, long itemId) {
        locks.bind(workspaceId);
        var head = numbers.read(workspaceId, itemId).orElse(null);
        return new Picture(
                head == null ? 0 : head.n(),
                head == null ? "" : head.revision(),
                problemRows.read(workspaceId, itemId),
                entryRows.read(workspaceId, itemId));
    }
}
