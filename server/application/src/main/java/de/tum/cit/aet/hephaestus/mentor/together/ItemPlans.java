package de.tum.cit.aet.hephaestus.mentor.together;

import de.tum.cit.aet.hephaestus.mentor.together.Answer.Done;
import de.tum.cit.aet.hephaestus.mentor.together.Answer.Reason;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The feedback plan of an item: its news, its results, its entries, and what a Mentor tells from it. Each step is one
 * transaction under the lock of the item's number ({@link PlanLock}). A caller that is already in a transaction joins
 * it, so results and their plan entries are written in one step. {@link ItemSends} has the sends to the work.
 *
 * <p>The session runtime holds the reference of each step: {@code runtime/src/together/protocol.ts}.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ItemPlans {
    /** The time and the reason follow. The news has no other place for a time. */
    private static final String REFUSED = "a person asked for a review in a comment, and none started at ";

    private static final String REASON = ": ";
    private static final String UNANSWERED = "unanswered:";

    private final PlanLock locks;
    private final ItemNumberRepository numbers;
    private final ItemNewsRepository newsRows;
    private final PlanProblemRepository problemRows;
    private final PlanEntryRepository entryRows;
    private final PlanAdviceRepository adviceRows;
    private final EndedSessionRepository endedRows;
    private final PersonQuietRepository quietRows;
    private final SessionItemReadRepository reads;
    private final Clock clock;

    /**
     * One result of a completed review. A problem that is not seen at this revision is repaired.
     *
     * @param serious severity MAJOR or CRITICAL
     * @param where where the review saw it; null keeps what an earlier review said
     * @param names the names in the finding; null keeps what an earlier review said
     */
    public record Result(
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
        public static Result found(
                UUID problem,
                String person,
                boolean personal,
                boolean serious,
                @Nullable String statement,
                List<Where> quotes) {
            AboutText.Found found = AboutText.placeOf(statement == null ? "" : statement, quotes);
            return new Result(problem, List.of(person), true, personal, serious, found.where(), found.names());
        }

        /** A problem that a review no longer saw. */
        public static Result gone(UUID problem) {
            return new Result(problem, List.of(), false, false, false, null, null);
        }
    }

    /** What another look at the same revision did to a result. */
    public enum Look {
        CONFIRMED,
        CHANGED,
        WITHDRAWN,
    }

    public record Taken(List<EntryKey> takeBack) {}

    public record Held(EntryKey key, @Nullable String hold) {}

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

    /** A review ended. Its results are in the plan already, because each run gives them when it closes. */
    @Transactional
    public long reviewEnded(long workspaceId, long itemId, String id) {
        return locks.lock(workspaceId, itemId).arrive(id, PlanLock.ENDED_REVIEW, List.of(), Stops.NEVER, null);
    }

    /** A person asked for a review in a comment, and it ended. The work session decides whether and how it answers. */
    @Transactional
    public long asked(long workspaceId, long itemId, String id, String thread, String what) {
        return locks.lock(workspaceId, itemId).arrive(id, what, List.of(Touch.thread(thread)), Stops.ONCE, null);
    }

    /**
     * A person asked for a review in a comment, and none started. This only keeps the fact and wakes the work session,
     * which decides whether the comment gets an answer.
     *
     * @param why the reason in words that everybody who can read the work may read
     */
    @Transactional
    public long refused(long workspaceId, long itemId, String id, String thread, String why) {
        return locks.lock(workspaceId, itemId)
                .tellWork(id, REFUSED + clock.instant() + REASON + why, List.of(Touch.thread(thread)));
    }

    /** A request that started no review, with the time when this was decided. */
    public record Refusal(String id, String thread, Instant at, String why) {
        private static Refusal of(News news) {
            String text = news.what().substring(REFUSED.length());
            int end = text.indexOf(REASON);
            return new Refusal(
                    news.id(),
                    news.touches().getFirst().substring(Touch.THREAD.length()),
                    Instant.parse(text.substring(0, end)),
                    text.substring(end + REASON.length()));
        }
    }

    /**
     * Holds the plan until the transaction ends, so nobody else answers or sends meanwhile.
     *
     * @return the number of the item, which cannot change meanwhile
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public long hold(long workspaceId, long itemId) {
        return locks.lock(workspaceId, itemId).n();
    }

    /** The requests that started no review and that the plan does not keep as unanswered. */
    @Transactional(readOnly = true)
    public List<Refusal> refusals(long workspaceId, long itemId) {
        locks.bind(workspaceId);
        List<News> news = newsRows.after(workspaceId, itemId, 0).stream()
                .map(ItemNews::news)
                .toList();
        Set<String> ids = news.stream().map(News::id).collect(Collectors.toSet());
        return news.stream()
                .filter(one -> one.what().startsWith(REFUSED) && !ids.contains(UNANSWERED + one.id()))
                .map(Refusal::of)
                .toList();
    }

    /**
     * The number up to which the work session has read everything once it decided about the refused requests. Empty
     * when other news waits for it, or the item has no news at all.
     */
    @Transactional(readOnly = true)
    public Optional<Long> onlyRefusals(long workspaceId, long itemId) {
        locks.bind(workspaceId);
        // Read first: news that arrives meanwhile has a higher number, so it stays unread.
        Optional<Long> head = numbers.find(workspaceId, itemId).map(ItemNumber::getN);
        String session = Sessions.work(itemId);
        List<News> unread = reads.unreadOfItem(workspaceId, session, itemId).stream()
                .flatMap(followed -> locks.unread(workspaceId, itemId, session, followed.read()).stream())
                .toList();
        if (!unread.stream()
                .allMatch(one -> one.what().startsWith(REFUSED) || one.id().startsWith(UNANSWERED)))
            return Optional.empty();
        return unread.isEmpty() ? head : Optional.of(unread.getLast().n());
    }

    /** No text answers the comment that asked. The plan keeps why. */
    @Transactional
    public long unanswered(long workspaceId, long itemId, String id, String thread, String why) {
        return locks.lock(workspaceId, itemId)
                .arrive(
                        UNANSWERED + id,
                        "the comment gets no answer: " + why,
                        List.of(Touch.thread(thread)),
                        Stops.NEVER,
                        null);
    }

    /** Whether the item has this piece of news. */
    @Transactional(readOnly = true)
    public boolean has(long workspaceId, long itemId, String id) {
        locks.bind(workspaceId);
        return newsRows.numberOf(workspaceId, itemId, id).isPresent();
    }

    /**
     * The results of a review. A new problem gets a planned entry for each person and place. A known problem keeps
     * its entries: what was said is not said again.
     */
    @Transactional
    public long reviewCompleted(long workspaceId, long itemId, String id, String revision, List<Result> results) {
        PlanLock.Step step = locks.lock(workspaceId, itemId);
        if (step.arrived(id) != null) {
            return step.n();
        }
        if (step.head.getRevision().isEmpty()) {
            // The item was reviewed before its first push arrived here.
            step.head.revision(revision);
        }
        List<String> touches = new ArrayList<>();
        for (Result result : results) {
            PlanProblem known = step.problems.get(result.problem());
            if (known != null) {
                known.located(result.where(), result.names());
            }
            Problem.State state = result.seen() ? Problem.State.OPEN : Problem.State.REPAIRED;
            if (known == null) {
                if (result.seen()) {
                    PlanProblem problem = problemRows.save(new PlanProblem(
                            workspaceId, itemId, result.problem(), revision, result.personal(), result.serious()));
                    problem.located(result.where(), result.names());
                    step.problems.put(result.problem(), problem);
                    step.plan(problem, result.people());
                }
            } else if (known.getState() != state && known.getState() != Problem.State.WITHDRAWN) {
                known.changed(state, revision);
                touches.add(Touch.result(known.problemId()));
                step.changed(known);
            }
        }
        return step.arrive(
                id, PlanLock.COMPLETED_REVIEW, touches, touches.isEmpty() ? Stops.NEVER : Stops.ALWAYS, null);
    }

    /** Another look confirmed, changed or withdrew a result. Confirmed is known and stops nothing. */
    @Transactional
    public long resultChanged(long workspaceId, long itemId, String id, UUID problemId, Look look) {
        PlanLock.Step step = locks.lock(workspaceId, itemId);
        PlanProblem problem = step.problems.get(problemId);
        if (step.arrived(id) != null || problem == null || problem.getState() == Problem.State.WITHDRAWN) {
            return step.n();
        }
        if (look == Look.CONFIRMED) {
            return step.arrive(id, "result confirmed", List.of(), Stops.NEVER, null);
        }
        problem.changed(look == Look.WITHDRAWN ? Problem.State.WITHDRAWN : problem.getState());
        long n = step.arrive(
                id,
                "result " + look.name().toLowerCase(Locale.ROOT),
                List.of(Touch.result(problemId)),
                Stops.ALWAYS,
                null);
        step.changed(problem);
        return n;
    }

    /**
     * A briefing changed or ended, or a person said "please don't". A briefing about one person stops the sends to
     * that person. A briefing without a person stops every send on the item.
     */
    @Transactional
    public long briefingChanged(long workspaceId, long itemId, String id, String by, @Nullable Long person) {
        return locks.lock(workspaceId, itemId)
                .arrive(
                        id,
                        "briefing",
                        List.of(person == null ? Touch.BRIEFING : Touch.briefing(People.person(person))),
                        Stops.ALWAYS,
                        by);
    }

    /**
     * A person wants quiet until a time, or no longer ({@code until} null). It
     * holds for every item, so each item with something still to tell them gets the news. Something serious does not
     * wait.
     */
    @Transactional
    public void quiet(long workspaceId, String id, @Nullable String by, long person, @Nullable Instant until) {
        locks.bind(workspaceId);
        PersonQuiet row = quietRows.find(workspaceId, person).orElse(null);
        if (until == null) {
            quietRows.end(workspaceId, person);
        } else if (row == null) {
            quietRows.save(new PersonQuiet(workspaceId, person, until));
        } else {
            row.until(until);
        }
        String name = People.person(person);
        tellItemsOf(
                workspaceId,
                person,
                id,
                by,
                until == null ? name + " wants quiet no longer" : name + " wants quiet until " + until);
    }

    /** The time of a quiet time has come. One that the person made longer meanwhile stays. */
    @Transactional
    public boolean endQuietTime(Over over, Instant now) {
        locks.bind(over.workspaceId());
        if (quietRows.deleteOver(over.workspaceId(), over.person(), now) == 0) {
            return false;
        }
        tellItemsOf(
                over.workspaceId(),
                over.person(),
                "quiet-over:" + over.person() + ":" + over.until(),
                null,
                People.person(over.person()) + " wants quiet no longer");
        return true;
    }

    private void tellItemsOf(long workspaceId, long person, String id, @Nullable String by, String what) {
        for (long itemId : entryRows.itemsOf(workspaceId, person, List.of(Entry.State.PLANNED, Entry.State.SAYING))) {
            locks.lock(workspaceId, itemId)
                    .arrive(id, what, List.of(Touch.briefing(People.person(person))), Stops.ALWAYS, by);
        }
    }

    /** A quiet time whose day has come. */
    public record Over(long workspaceId, long person, Instant until) {}

    /** The workspaces where a quiet time is over. */
    List<Long> workspacesWithQuietOver(Instant now) {
        return quietRows.workspacesWithQuietOver(now);
    }

    /** The quiet times that are over. The clock ends each with {@link #endQuietTime}. */
    @Transactional(readOnly = true)
    public List<Over> quietTimesOver(long workspaceId, Instant now) {
        locks.bind(workspaceId);
        return quietRows.over(workspaceId, now).stream()
                .map(one -> new Over(one.workspaceId(), one.person(), one.getUntil()))
                .toList();
    }

    /** Until when a person wants quiet. Null when they do not. */
    @Transactional(readOnly = true)
    public @Nullable Instant quietUntil(long workspaceId, long person) {
        locks.bind(workspaceId);
        return quietRows
                .find(workspaceId, person)
                .map(PersonQuiet::getUntil)
                .filter(until -> until.isAfter(clock.instant()))
                .orElse(null);
    }

    /**
     * What a Mentor wants to add.
     *
     * @param released the person released the words, or everybody on the work may open their sources
     */
    public record Word(
            Advice.Kind kind,
            @Nullable String text,
            @Nullable String until,
            boolean released) {}

    /**
     * What a Mentor adds after a review. Everybody who reads the work session reads it, so it needs the person's
     * release or sources that everybody on the work may open.
     */
    @Transactional
    public Answer<Advice> advise(long workspaceId, long itemId, String id, String mentor, long person, Word word) {
        PlanLock.Step step = locks.lock(workspaceId, itemId);
        if (!mentor.equals(Sessions.mentor(workspaceId, person))) {
            return step.refuse(Reason.NOT_YOURS);
        }
        if (!word.released() && word.kind() != Advice.Kind.NOTHING) {
            return step.refuse(Reason.NOT_RELEASED);
        }
        PlanAdvice row = adviceRows.of(workspaceId, itemId).stream()
                .filter(old -> old.person() == person)
                .findFirst()
                .orElse(null);
        if (step.arrived(id) == null) {
            long n = step.arrive(
                    id,
                    "advice " + word.kind().name().toLowerCase(Locale.ROOT),
                    List.of(Touch.advice(People.person(person))),
                    word.kind() == Advice.Kind.NOTHING ? Stops.NEVER : Stops.ONCE,
                    mentor);
            if (row == null) {
                row = new PlanAdvice(workspaceId, itemId, person);
            }
            row.replace(word.kind(), word.text(), word.until(), n);
            row = adviceRows.save(row);
        }
        return new Done<>(step.n(), Objects.requireNonNull(row).advice());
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
     * A Mentor takes private entries before it talks about them. Its standing answer confirms the token. A problem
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
            boolean correction = entry.getState() == Entry.State.SAID;
            entry.saying(token);
            if (!correction) {
                step.claim(entry);
            }
            step.arrive(
                    "taken:" + key.text() + ":" + token,
                    "being said privately",
                    List.of(Touch.entry(key)),
                    Stops.NEVER,
                    by);
        }
        return new Done<>(step.n(), new Taken(takeBack));
    }

    /**
     * The Mentor's answer stands with this text, or it never came (null). A point that the answer is not about is
     * free again. A second call changes nothing.
     */
    @Transactional
    public long spoken(long workspaceId, long itemId, String by, String token, @Nullable String text) {
        PlanLock.Step step = locks.lock(workspaceId, itemId);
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
            step.tell(
                    entry,
                    correction ? Intent.Kind.TAKE_BACK : Intent.Kind.TELL,
                    token,
                    taken == null ? step.n() : taken);
            step.arrive(
                    "spoken:" + token + ":" + key.text(), "said privately", List.of(Touch.entry(key)), Stops.NEVER, by);
        }
        return step.n();
    }

    /** A session ended or failed for good. What it held is free; what only it could tell is closed with the reason. */
    @Transactional
    public long ended(long workspaceId, long itemId, String session) {
        PlanLock.Step step = locks.lock(workspaceId, itemId);
        if (step.gone.contains(session)) {
            return step.n();
        }
        endedRows.save(new EndedSession(workspaceId, itemId, session));
        for (PlanEntry entry : step.entries.values()) {
            if (entry.place() != Place.PRIVATE || !step.writerOf(entry).equals(session)) {
                continue;
            }
            if (entry.getState() == Entry.State.PLANNED || entry.getState() == Entry.State.SAYING) {
                boolean taken = entry.getState() == Entry.State.SAYING;
                entry.close(PlanLock.MENTOR_ENDED);
                if (taken) {
                    step.freeAgain(step.otherPlace(entry));
                }
            }
            entry.owes(false);
        }
        for (PlanAdvice advice : adviceRows.of(workspaceId, itemId)) {
            if (Sessions.mentor(workspaceId, advice.person()).equals(session)) {
                adviceRows.forget(workspaceId, itemId, advice.person());
            }
        }
        return step.arrive("ended:" + session, "session ended", List.of(), Stops.NEVER, null);
    }

    /** The entries that a session holds. A Mentor that restarts asks this and frees what it did not say. */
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

    @Transactional(readOnly = true)
    public Picture picture(long workspaceId, long itemId) {
        locks.bind(workspaceId);
        ItemNumber head = numbers.find(workspaceId, itemId).orElse(null);
        return new Picture(
                head == null ? 0 : head.getN(),
                head == null ? "" : head.getRevision(),
                problemRows.of(workspaceId, itemId).stream()
                        .map(PlanProblem::problem)
                        .toList(),
                entryRows.of(workspaceId, itemId).stream().map(PlanEntry::entry).toList(),
                adviceRows.of(workspaceId, itemId).stream()
                        .map(PlanAdvice::advice)
                        .toList());
    }
}
