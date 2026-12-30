package de.tum.cit.aet.hephaestus.mentor.together;

import de.tum.cit.aet.hephaestus.mentor.together.Answer.Done;
import de.tum.cit.aet.hephaestus.mentor.together.Answer.Reason;
import de.tum.cit.aet.hephaestus.mentor.together.Answer.Refused;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The feedback plan of an item and the check before a send. Each method is one transaction under the lock of the
 * item's number. A caller that is already in a transaction joins it, so results and their plan entries are written
 * in one step.
 *
 * <p>The session runtime holds the reference of each step: {@code runtime/src/together/protocol.ts}.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ItemPlans {
    private static final String MENTOR_ENDED = "the Mentor ended";
    private static final String COMPLETED_REVIEW = "completed review";

    private final ItemNumberRepository numbers;
    private final ItemNewsRepository newsRows;
    private final PlanProblemRepository problemRows;
    private final PlanEntryRepository entryRows;
    private final SendIntentRepository intentRows;
    private final PlanAdviceRepository adviceRows;
    private final SendPassRepository passes;
    private final EndedSessionRepository endedRows;
    private final PersonQuietRepository quietRows;
    private final Clock clock;
    private final ApplicationEventPublisher events;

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

    /**
     * A send with the state it was decided on: the number that the sender saw and what its text depends on. The text,
     * the anchor and the words are checked and not stored.
     *
     * @param text what people will read
     * @param anchor where the text stands on the work
     * @param words for each entry whose problem has no place or name of its own: the words of the text that tell it
     */
    public record Send(
            String key,
            String by,
            Intent.Kind kind,
            List<EntryKey> covers,
            List<String> dependsOn,
            long seen,
            String text,
            @Nullable Where anchor,
            Map<EntryKey, String> words) {}

    /** The answer to a sender that wants to start a write. */
    public enum Start {
        GO,
        /** Not wanted any more, and no try has started: {@link #notAttempted} frees the entries. */
        STOPPED_BEFORE_A_TRY,
        /**
         * Not wanted any more, but an earlier try has started. The entries stay held until the tool proves that
         * nothing was written ({@link #notAttempted}), or a receipt arrives, or the send ends uncertain.
         */
        STOPPED_AFTER_A_TRY,
        /** The send has its outcome already. */
        ENDED,
        UNKNOWN,
    }

    public record Go(Start start, @Nullable Intent intent) {
        public boolean go() {
            return start == Start.GO;
        }
    }

    public record Taken(List<EntryKey> takeBack) {}

    public record Held(EntryKey key, @Nullable String hold) {}

    /** A new revision. It stops every send that was decided before it. */
    @Transactional
    public long push(long workspaceId, long itemId, String id, String revision) {
        Step step = lock(workspaceId, itemId);
        if (step.arrived(id) != null) {
            return step.n();
        }
        step.head.revision(revision);
        return step.arrive(id, "revision", List.of(Touch.REVISION), Stops.ALWAYS, null);
    }

    /** A reply of a person in a thread. It is one more voice. */
    @Transactional
    public long reply(long workspaceId, long itemId, String id, String thread) {
        return lock(workspaceId, itemId).arrive(id, "reply", List.of(Touch.thread(thread)), Stops.ONCE, null);
    }

    @Transactional
    public long reviewStarted(long workspaceId, long itemId, String id) {
        return lock(workspaceId, itemId).arrive(id, "review started", List.of(), Stops.NEVER, null);
    }

    /**
     * The results of a review. A new problem gets a planned entry for each person and place. A known problem keeps
     * its entries: what was said is not said again.
     */
    @Transactional
    public long reviewCompleted(long workspaceId, long itemId, String id, String revision, List<Result> results) {
        Step step = lock(workspaceId, itemId);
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
        return step.arrive(id, COMPLETED_REVIEW, touches, touches.isEmpty() ? Stops.NEVER : Stops.ALWAYS, null);
    }

    /** Another look confirmed, changed or withdrew a result. Confirmed is known and stops nothing. */
    @Transactional
    public long resultChanged(long workspaceId, long itemId, String id, UUID problemId, Look look) {
        Step step = lock(workspaceId, itemId);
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
        return lock(workspaceId, itemId)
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
            lock(workspaceId, itemId)
                    .arrive(id, what, List.of(Touch.briefing(People.person(person))), Stops.ALWAYS, by);
        }
    }

    /** A quiet time whose day has come. */
    public record Over(long workspaceId, long person, Instant until) {}

    /** The quiet times that are over, in every workspace. The clock ends each with {@link #endQuietTime}. */
    List<Over> quietTimesOver(Instant now) {
        return quietRows.over(now).stream()
                .map(one -> new Over(one.workspaceId(), one.person(), one.getUntil()))
                .toList();
    }

    /** Until when a person wants quiet. Null when they do not. */
    @Transactional(readOnly = true)
    public @Nullable Instant quietUntil(long workspaceId, long person) {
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
        Step step = lock(workspaceId, itemId);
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
        Step step = lock(workspaceId, itemId);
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
     * The check before a send. It saves the intent and claims the entries, or refuses with the news. The same key a
     * second time returns the first answer.
     */
    @Transactional
    public Answer<Intent> send(long workspaceId, long itemId, Send request) {
        Step step = lock(workspaceId, itemId);
        SendIntent known = intentRows.find(workspaceId, itemId, request.key()).orElse(null);
        if (known != null) {
            return known.getState() == Intent.State.NOT_ATTEMPTED || known.getState() == Intent.State.FAILED
                    ? step.refuse(Reason.STALE)
                    : new Done<>(step.n(), known.intent());
        }
        for (EntryKey key : request.covers()) {
            PlanEntry entry = step.entries.get(key);
            if (entry == null) {
                return step.refuse(Reason.UNKNOWN);
            }
            if (entry.place() != Place.WORK || !request.by().equals(Sessions.work(itemId))) {
                return step.refuse(Reason.NOT_YOURS);
            }
            boolean free = request.kind() == Intent.Kind.TELL
                    ? entry.getState() == Entry.State.PLANNED
                    : entry.getState() == Entry.State.SAID && entry.isOwes();
            if (!free) {
                return step.refuse(entry.isElsewhere() ? Reason.TOLD : Reason.HELD);
            }
            if (request.kind() == Intent.Kind.TELL && step.waitsForQuiet(entry)) {
                return step.refuse(Reason.QUIET);
            }
        }
        List<News> news =
                step.unseen(request.by(), request.seen(), step.touchesOf(request.covers(), request.dependsOn()));
        SendPass pass = passes.find(workspaceId, itemId, request.by()).orElse(null);
        boolean readSinceRefusal = pass != null && request.seen() >= pass.getN();
        boolean stopped = news.stream()
                .anyMatch(one -> one.stops() == Stops.ALWAYS || (one.stops() == Stops.ONCE && !readSinceRefusal));
        if (stopped) {
            if (pass == null) {
                pass = new SendPass(workspaceId, itemId, request.by());
            }
            pass.refusedAt(step.n());
            passes.save(pass);
            return new Refused<>(Reason.STALE, step.n(), step.since(request.by(), request.seen()));
        }
        if (request.kind() == Intent.Kind.TELL) {
            List<Problem> problems =
                    step.problems.values().stream().map(PlanProblem::problem).toList();
            for (EntryKey key : request.covers()) {
                PlanProblem problem = step.problems.get(key.problem());
                if (!AboutText.tells(
                        problems,
                        problem == null ? null : problem.problem(),
                        key,
                        request.text(),
                        request.anchor(),
                        request.words())) {
                    return step.refuse(Reason.NOT_IN_TEXT);
                }
            }
        }
        if (pass != null) {
            passes.used(workspaceId, itemId, request.by());
        }
        SendIntent intent = intentRows.save(new SendIntent(
                workspaceId,
                itemId,
                request.key(),
                request.by(),
                request.kind(),
                request.covers(),
                request.dependsOn(),
                request.seen()));
        for (EntryKey key : request.covers()) {
            PlanEntry entry = Objects.requireNonNull(step.entries.get(key));
            entry.saying(request.key());
            if (request.kind() == Intent.Kind.TELL) {
                step.claim(entry);
            }
        }
        step.arrive(
                "intent:" + request.key(),
                "being said",
                request.covers().stream().map(Touch::entry).toList(),
                Stops.NEVER,
                request.by());
        return new Done<>(step.n(), intent.intent());
    }

    /**
     * The sender asks before each start of a write, also the first: is this send still wanted? News that stops always
     * and arrived after the sender decided makes it unwanted. The answer no changes nothing here, because the caller
     * then ends the action in its own transaction and reports it with {@link #notAttempted}.
     */
    @Transactional
    public Go attempt(long workspaceId, long itemId, String key) {
        Step step = lock(workspaceId, itemId);
        SendIntent intent = intentRows.find(workspaceId, itemId, key).orElse(null);
        if (intent == null) {
            return new Go(Start.UNKNOWN, null);
        }
        if (!intent.open()) {
            return new Go(Start.ENDED, intent.intent());
        }
        if (step.unseen(intent).stream().anyMatch(one -> one.stops() == Stops.ALWAYS)) {
            boolean tried = intent.getState() == Intent.State.ATTEMPTING;
            return new Go(tried ? Start.STOPPED_AFTER_A_TRY : Start.STOPPED_BEFORE_A_TRY, intent.intent());
        }
        intent.state(Intent.State.ATTEMPTING);
        return new Go(Start.GO, intent.intent());
    }

    /** The send ended before the tool was reached. Its entries are free again. */
    @Transactional
    public long notAttempted(long workspaceId, long itemId, String key) {
        Step step = lock(workspaceId, itemId);
        SendIntent intent = intentRows.find(workspaceId, itemId, key).orElse(null);
        if (intent == null || !intent.open()) {
            return step.n();
        }
        step.release(intent);
        return step.arrive("ended:" + key, "not sent", List.of(), Stops.NEVER, null);
    }

    /** The tool refused the send and wrote nothing. Its entries are free again, with the reason. */
    @Transactional
    public long failed(long workspaceId, long itemId, String key, String reason) {
        Step step = lock(workspaceId, itemId);
        SendIntent intent = intentRows.find(workspaceId, itemId, key).orElse(null);
        if (intent == null || !intent.open()) {
            return step.n();
        }
        step.release(intent);
        intent.failed(reason);
        for (EntryKey covered : intent.covered()) {
            PlanEntry entry = step.entries.get(covered);
            if (entry != null && entry.getState() == Entry.State.PLANNED) {
                entry.reason(reason);
            }
        }
        return step.arrive("failed:" + key, "the tool refused the text: " + reason, touches(intent), Stops.ONCE, null);
    }

    /**
     * The sender stopped looking and nobody could prove what the try did. The entries stay held, because a second
     * comment is worse than a late one. A person who looks decides with {@link #settle}; a receipt that still arrives
     * decides it too.
     */
    @Transactional
    public long uncertain(long workspaceId, long itemId, String key) {
        Step step = lock(workspaceId, itemId);
        SendIntent intent = intentRows.find(workspaceId, itemId, key).orElse(null);
        if (intent == null || intent.getState() != Intent.State.ATTEMPTING) {
            return step.n();
        }
        intent.state(Intent.State.UNCERTAIN);
        for (EntryKey covered : intent.covered()) {
            PlanEntry entry = step.entries.get(covered);
            if (entry != null && key.equals(entry.getHeld())) {
                entry.unsure();
            }
        }
        return step.arrive("uncertain:" + key, "not proven that the text was sent", touches(intent), Stops.ONCE, null);
    }

    /** A person looked at the work and says whether an unproven send is there. The caller checks who may say it. */
    @Transactional
    public long settle(long workspaceId, long itemId, String key, boolean sent) {
        Step step = lock(workspaceId, itemId);
        SendIntent intent = intentRows.find(workspaceId, itemId, key).orElse(null);
        if (intent == null || intent.getState() != Intent.State.UNCERTAIN) {
            return step.n();
        }
        if (sent) {
            return confirm(step, key, "seen by a person");
        }
        step.release(intent);
        return step.arrive(
                "settled:" + key, "a person saw that the text was not sent", touches(intent), Stops.ONCE, null);
    }

    /** The tool confirmed the send. A result that changed meanwhile leaves the correction owed. */
    @Transactional
    public long receipt(long workspaceId, long itemId, String key, String nativeId) {
        return confirm(lock(workspaceId, itemId), key, nativeId);
    }

    private long confirm(Step step, String key, String nativeId) {
        SendIntent intent = intentRows.find(step.workspaceId, step.itemId, key).orElse(null);
        if (intent == null || intent.getState() == Intent.State.CONFIRMED) {
            return step.n();
        }
        boolean endedBefore =
                intent.getState() == Intent.State.NOT_ATTEMPTED || intent.getState() == Intent.State.FAILED;
        intent.confirmed(nativeId);
        List<String> touches = touches(intent);
        if (endedBefore) {
            // The tool was past the time in which a call can land, and it landed. The plan has moved on, so the
            // writer of the place removes what was sent.
            return step.arrive("receipt:" + key, "sent after all", touches, Stops.ALWAYS, null);
        }
        for (EntryKey covered : intent.covered()) {
            PlanEntry entry = step.entries.get(covered);
            if (entry == null || !key.equals(entry.getHeld())) {
                continue;
            }
            entry.said();
            step.tell(entry, intent.getKind(), nativeId, intent.getSeen());
        }
        return step.arrive("receipt:" + key, "said", touches, Stops.NEVER, intent.getBy());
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
        Step step = lock(workspaceId, itemId);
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
        Step step = lock(workspaceId, itemId);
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
        Step step = lock(workspaceId, itemId);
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
                entry.close(MENTOR_ENDED);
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
        return entryRows.of(workspaceId, itemId).stream()
                .filter(entry -> entry.getState() == Entry.State.SAYING
                        && writerOf(workspaceId, itemId, entry).equals(by))
                .map(entry -> new Held(entry.key(), entry.getHeld()))
                .toList();
    }

    /** The news that a session has not read. A session's own news is not news to it. */
    @Transactional(readOnly = true)
    public List<News> since(long workspaceId, long itemId, String by, long seen) {
        return unread(workspaceId, itemId, by, seen);
    }

    private List<News> unread(long workspaceId, long itemId, String by, long seen) {
        return newsRows.after(workspaceId, itemId, seen).stream()
                .map(ItemNews::news)
                .filter(news -> !by.equals(news.by()))
                .toList();
    }

    /** The news on a send's own ground that arrived after its sender decided. */
    @Transactional(readOnly = true)
    public List<News> after(long workspaceId, long itemId, String key) {
        SendIntent intent = intentRows.find(workspaceId, itemId, key).orElse(null);
        if (intent == null) {
            return List.of();
        }
        Map<EntryKey, PlanEntry> entries = new LinkedHashMap<>();
        entryRows.of(workspaceId, itemId).forEach(entry -> entries.put(entry.key(), entry));
        Set<String> touches = touchesOf(entries, intent.covered(), intent.grounds());
        return unread(workspaceId, itemId, intent.getBy(), intent.getSeen()).stream()
                .filter(news -> news.touches().stream().anyMatch(touches::contains))
                .toList();
    }

    @Transactional(readOnly = true)
    public Picture picture(long workspaceId, long itemId) {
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

    private Step lock(long workspaceId, long itemId) {
        numbers.start(workspaceId, itemId);
        ItemNumber head = numbers.lock(workspaceId, itemId)
                .orElseThrow(() -> new IllegalArgumentException("The workspace has no such item."));
        return new Step(head);
    }

    private static List<String> touches(SendIntent intent) {
        return intent.covered().stream().map(Touch::entry).toList();
    }

    private static String writerOf(long workspaceId, long itemId, PlanEntry entry) {
        return entry.place() == Place.WORK
                ? Sessions.work(itemId)
                : Objects.requireNonNull(People.mentor(workspaceId, entry.person()));
    }

    private static Set<String> touchesOf(
            Map<EntryKey, PlanEntry> entries, List<EntryKey> covers, List<String> dependsOn) {
        Set<String> touches = new LinkedHashSet<>();
        touches.add(Touch.REVISION);
        touches.add(Touch.BRIEFING);
        touches.addAll(dependsOn);
        for (EntryKey key : covers) {
            if (entries.containsKey(key)) {
                touches.add(Touch.entry(key));
                touches.add(Touch.result(key.problem()));
                touches.add(Touch.briefing(key.person()));
                touches.add(Touch.advice(key.person()));
            }
        }
        return touches;
    }

    /** One item under the lock of its number. */
    private final class Step {
        private final ItemNumber head;
        private final long workspaceId;
        private final long itemId;
        private final Map<UUID, PlanProblem> problems = new LinkedHashMap<>();
        private final Map<EntryKey, PlanEntry> entries = new LinkedHashMap<>();
        private final Set<String> gone;
        private final Set<String> woken = new HashSet<>();

        Step(ItemNumber head) {
            this.head = head;
            this.workspaceId = head.getWorkspaceId();
            this.itemId = head.getItemId();
            problemRows.of(workspaceId, itemId).forEach(problem -> problems.put(problem.problemId(), problem));
            entryRows.of(workspaceId, itemId).forEach(entry -> entries.put(entry.key(), entry));
            this.gone = Set.copyOf(endedRows.of(workspaceId, itemId));
        }

        long n() {
            return head.getN();
        }

        @Nullable
        Long arrived(String id) {
            return newsRows.numberOf(workspaceId, itemId, id).orElse(null);
        }

        /** Record a piece of news. The same id a second time changes nothing and returns the first number. */
        long arrive(String id, String what, List<String> touches, Stops stops, @Nullable String by) {
            Long known = arrived(id);
            if (known != null) {
                return known;
            }
            long n = head.raise();
            newsRows.save(new ItemNews(workspaceId, itemId, n, id, what, touches, stops, by));
            if (stops != Stops.NEVER || what.equals(COMPLETED_REVIEW)) {
                wake(what, touches, by);
            }
            return n;
        }

        /**
         * News that can stop a send, and a completed review, wake the sessions that they concern. Other news waits
         * until a session looks. All of it concerns the work session.
         */
        private void wake(String what, List<String> touches, @Nullable String by) {
            Set<String> sessions = new LinkedHashSet<>();
            sessions.add(Sessions.work(itemId));
            for (PlanEntry entry : entries.values()) {
                String mentor = People.mentor(workspaceId, entry.person());
                boolean concerned = what.equals(COMPLETED_REVIEW)
                        ? entry.place() == Place.PRIVATE && entry.getState() == Entry.State.PLANNED
                        : touches.contains(Touch.result(entry.problemId()));
                if (mentor != null && concerned) {
                    sessions.add(mentor);
                }
            }
            for (String session : sessions) {
                if (!session.equals(by) && !gone.contains(session) && woken.add(session)) {
                    events.publishEvent(new SessionWoken(workspaceId, session));
                }
            }
        }

        <T> Answer<T> refuse(Reason reason) {
            return new Refused<>(reason, n(), List.of());
        }

        String writerOf(PlanEntry entry) {
            return ItemPlans.writerOf(workspaceId, itemId, entry);
        }

        Set<String> touchesOf(List<EntryKey> covers, List<String> dependsOn) {
            return ItemPlans.touchesOf(entries, covers, dependsOn);
        }

        List<News> since(String by, long seen) {
            return newsRows.after(workspaceId, itemId, seen).stream()
                    .map(ItemNews::news)
                    .filter(news -> !by.equals(news.by()))
                    .toList();
        }

        List<News> unseen(String by, long seen, Set<String> touches) {
            return since(by, seen).stream()
                    .filter(news -> news.touches().stream().anyMatch(touches::contains))
                    .toList();
        }

        List<News> unseen(SendIntent intent) {
            return unseen(intent.getBy(), intent.getSeen(), touchesOf(intent.covered(), intent.grounds()));
        }

        void plan(PlanProblem problem, List<String> people) {
            for (String person : people) {
                for (Place place : problem.isPersonal() ? List.of(Place.PRIVATE) : List.of(Place.WORK, Place.PRIVATE)) {
                    EntryKey key = new EntryKey(problem.problemId(), person, place);
                    String mentor = People.mentor(workspaceId, person);
                    if (entries.containsKey(key) || (place == Place.PRIVATE && mentor == null)) {
                        continue;
                    }
                    PlanEntry entry = new PlanEntry(workspaceId, itemId, key);
                    if (place == Place.PRIVATE && gone.contains(mentor)) {
                        entry.close(MENTOR_ENDED);
                    }
                    entries.put(key, entryRows.save(entry));
                }
            }
        }

        void changed(PlanProblem problem) {
            for (PlanEntry entry : entries.values()) {
                if (!entry.problemId().equals(problem.problemId())) {
                    continue;
                }
                if (entry.getState() == Entry.State.PLANNED && problem.getState() != Problem.State.OPEN) {
                    entry.close(name(problem.getState()));
                } else if (entry.getState() == Entry.State.SAID && problem.getState() != Problem.State.REPAIRED) {
                    entry.owes(true);
                } else if (entry.getState() == Entry.State.SAYING && entry.place() == Place.WORK) {
                    SendIntent intent = entry.getHeld() == null
                            ? null
                            : intentRows
                                    .find(workspaceId, itemId, entry.getHeld())
                                    .orElse(null);
                    if (intent != null && intent.getState() == Intent.State.SAVED) {
                        release(intent);
                    }
                }
            }
        }

        void release(SendIntent intent) {
            intent.state(Intent.State.NOT_ATTEMPTED);
            for (EntryKey key : intent.covered()) {
                PlanEntry entry = entries.get(key);
                if (entry == null || !intent.key().equals(entry.getHeld())) {
                    continue;
                }
                if (intent.getKind() == Intent.Kind.TAKE_BACK) {
                    entry.said();
                } else {
                    reopen(entry);
                }
            }
        }

        @Nullable
        PlanEntry otherPlace(PlanEntry entry) {
            return entries.get(new EntryKey(
                    entry.problemId(), entry.person(), entry.place() == Place.WORK ? Place.PRIVATE : Place.WORK));
        }

        boolean serious(PlanEntry entry) {
            PlanProblem problem = problems.get(entry.problemId());
            return problem != null && problem.isSerious();
        }

        /** A private telling never closes the entry of a serious problem on the work. */
        boolean staysOnTheWork(PlanEntry entry) {
            return entry.place() == Place.WORK && serious(entry);
        }

        /** What waits because its person wants quiet. Something serious does not wait. */
        boolean waitsForQuiet(PlanEntry entry) {
            Long account = entry.getAccountId();
            return account != null
                    && !serious(entry)
                    && !quietRows
                            .among(workspaceId, List.of(account), clock.instant())
                            .isEmpty();
        }

        /** One voice for one point: who takes an entry closes the same point in the other place. */
        void claim(PlanEntry entry) {
            PlanEntry other = otherPlace(entry);
            if (other != null && other.getState() == Entry.State.PLANNED && !staysOnTheWork(other)) {
                other.closeElsewhere();
            }
        }

        /** The text of an entry never came. The point is free again, in both places. */
        void reopen(PlanEntry entry) {
            PlanEntry other = otherPlace(entry);
            PlanProblem problem = problems.get(entry.problemId());
            boolean toldThere =
                    other != null && (other.getState() == Entry.State.SAYING || other.getState() == Entry.State.SAID);
            if (problem == null || problem.getState() != Problem.State.OPEN) {
                entry.close(problem == null ? null : name(problem.getState()));
            } else if (toldThere && !staysOnTheWork(entry)) {
                entry.closeElsewhere();
            } else {
                entry.plan();
            }
            freeAgain(other);
        }

        void freeAgain(@Nullable PlanEntry entry) {
            if (entry == null || !entry.isElsewhere()) {
                return;
            }
            PlanProblem problem = problems.get(entry.problemId());
            boolean open = problem != null && problem.getState() == Problem.State.OPEN;
            boolean mentorGone = entry.place() == Place.PRIVATE && gone.contains(writerOf(entry));
            if (open && !mentorGone) {
                entry.freeAgain(true, null);
            } else if (mentorGone) {
                entry.freeAgain(false, MENTOR_ENDED);
            } else {
                entry.freeAgain(false, problem == null ? null : name(problem.getState()));
            }
        }

        void tell(PlanEntry entry, Intent.Kind kind, String nativeId, long decidedAt) {
            PlanProblem problem = problems.get(entry.problemId());
            String result = Touch.result(entry.problemId());
            // The result changed again after this text was decided: the correction is still owed.
            boolean later = (problem == null || problem.getState() != Problem.State.REPAIRED)
                    && newsRows.after(workspaceId, itemId, decidedAt).stream()
                            .map(ItemNews::news)
                            .anyMatch(news -> news.stops() == Stops.ALWAYS
                                    && news.touches().contains(result));
            if (kind == Intent.Kind.TAKE_BACK) {
                entry.tookBack();
            } else {
                entry.receipt(nativeId);
            }
            entry.owes(later);
        }

        private static String name(Problem.State state) {
            return state.name().toLowerCase(Locale.ROOT);
        }
    }
}
