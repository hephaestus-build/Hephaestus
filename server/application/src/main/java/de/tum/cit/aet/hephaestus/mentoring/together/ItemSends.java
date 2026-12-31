package de.tum.cit.aet.hephaestus.mentoring.together;

import de.tum.cit.aet.hephaestus.mentoring.together.Answer.Done;
import de.tum.cit.aet.hephaestus.mentoring.together.Answer.Reason;
import de.tum.cit.aet.hephaestus.mentoring.together.Answer.Refused;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The sends to the work: the check before each one, and what became of it. Each step is one transaction under the lock
 * of the item's number ({@link PlanLock}). A caller that is already in a transaction joins it.
 *
 * <p>The session runtime holds the reference of each step: {@code runtime/src/together/protocol.ts}.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ItemSends {
    private final PlanLock locks;
    private final PlanEntryRepository entryRows;
    private final SendIntentRepository intentRows;
    private final SendPassRepository passes;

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

    /**
     * The check before a send. It saves the intent and claims the entries, or refuses with the news. The same key a
     * second time returns the first answer.
     */
    @Transactional
    public Answer<Intent> send(long workspaceId, long itemId, Send request) {
        PlanLock.Step step = locks.lock(workspaceId, itemId);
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
        PlanLock.Step step = locks.lock(workspaceId, itemId);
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
        PlanLock.Step step = locks.lock(workspaceId, itemId);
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
        PlanLock.Step step = locks.lock(workspaceId, itemId);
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
        PlanLock.Step step = locks.lock(workspaceId, itemId);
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
        PlanLock.Step step = locks.lock(workspaceId, itemId);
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
        return confirm(locks.lock(workspaceId, itemId), key, nativeId);
    }

    private long confirm(PlanLock.Step step, String key, String nativeId) {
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

    /** The news on a send's own ground that arrived after its sender decided. */
    @Transactional(readOnly = true)
    public List<News> after(long workspaceId, long itemId, String key) {
        locks.bind(workspaceId);
        SendIntent intent = intentRows.find(workspaceId, itemId, key).orElse(null);
        if (intent == null) {
            return List.of();
        }
        Map<EntryKey, PlanEntry> entries = new LinkedHashMap<>();
        entryRows.of(workspaceId, itemId).forEach(entry -> entries.put(entry.key(), entry));
        Set<String> touches = PlanLock.touchesOf(entries, intent.covered(), intent.grounds());
        return locks.unread(workspaceId, itemId, intent.getBy(), intent.getSeen()).stream()
                .filter(news -> news.touches().stream().anyMatch(touches::contains))
                .toList();
    }

    private static List<String> touches(SendIntent intent) {
        return intent.covered().stream().map(Touch::entry).toList();
    }
}
