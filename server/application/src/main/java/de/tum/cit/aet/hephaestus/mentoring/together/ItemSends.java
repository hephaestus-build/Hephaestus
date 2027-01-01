package de.tum.cit.aet.hephaestus.mentoring.together;

import de.tum.cit.aet.hephaestus.context.evidence.Looked;
import de.tum.cit.aet.hephaestus.mentoring.together.Answer.Done;
import de.tum.cit.aet.hephaestus.mentoring.together.Answer.Reason;
import de.tum.cit.aet.hephaestus.mentoring.together.Answer.Refused;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.FindingWriters;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
 * The sends to the work: the check before each one, and what became of it. Each step is one transaction under the lock
 * of the item's number ({@link PlanLock}). A caller that is already in a transaction joins it.
 *
 * <p>The session runtime holds the reference of each step: {@code runtime/src/mentoring/sessions/together/protocol.ts}.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ItemSends {
    private final PlanLock locks;
    private final PlanEntryRepository entryRows;
    private final SendIntentRepository intentRows;
    private final SendPassRepository passes;
    private final FindingWriters writers;
    private final WorkspaceLocks workspaces;
    private final Clock clock;

    /**
     * A send with the state it was decided on: the number that the sender saw and what its text depends on. The text,
     * the notes and the words are checked and not stored.
     *
     * @param text what people will read
     * @param notes the texts that stand at a place of the work, sent together with the text
     * @param words for each entry whose problem has no place or name of its own: the words of the text that tell it
     * @param looked what the sender had looked at before it wrote the text, by the {@link Looked names} of a look; null when
     *     nobody can say
     */
    public record Send(
            String key,
            String by,
            Intent.Kind kind,
            List<EntryKey> covers,
            List<String> dependsOn,
            long seen,
            String text,
            List<Note> notes,
            Map<EntryKey, String> words,
            @Nullable Set<String> looked) {}

    public record Note(String text, Where anchor) {}

    /** What {@link #find} reads of a saved send without a lock. */
    public record Saved(long itemId, Intent.Kind kind, List<EntryKey> covers) {}

    /** @param by the person who looked; null when their account is gone */
    public record Settled(@Nullable Long by, Instant at) {}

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
        return claimSend(workspaceId, itemId, request, Map.of());
    }

    /** Pin each shared Finding when its entry is claimed, before any provider write. */
    @Transactional
    public Answer<Intent> send(long workspaceId, long itemId, Send request, Map<EntryKey, UUID> findings) {
        return claimSend(workspaceId, itemId, request, findings);
    }

    private Answer<Intent> claimSend(long workspaceId, long itemId, Send request, Map<EntryKey, UUID> findings) {
        PlanLock.Step step = locks.lock(workspaceId, itemId);
        SendIntent known = intentRows.find(workspaceId, itemId, request.key()).orElse(null);
        if (known != null) {
            return again(step, known);
        }
        for (EntryKey key : request.covers()) {
            PlanEntry entry = step.entries.get(key);
            if (entry == null) {
                return step.refuse(Reason.UNKNOWN);
            }
            if (entry.place() != Place.WORK || !request.by().equals(Sessions.shared(itemId))) {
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
        List<List<String>> parts = new ArrayList<>();
        List<Problem> problems =
                step.problems.values().stream().map(PlanProblem::problem).toList();
        for (EntryKey key : request.covers()) {
            PlanProblem problem = step.problems.get(key.problem());
            List<String> telling = request.kind() == Intent.Kind.TELL
                    ? AboutText.tells(problems, problem == null ? null : problem.problem(), key, request)
                    : List.of();
            if (request.kind() == Intent.Kind.TELL && telling.isEmpty()) {
                return step.refuse(Reason.NOT_IN_TEXT);
            }
            parts.add(telling);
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
                parts,
                request.dependsOn(),
                request.seen(),
                writers.of(workspaceId, findings(step, request.covers(), findings)),
                restsOn(workspaceId, itemId, request)));
        for (EntryKey key : request.covers()) {
            PlanEntry entry = Objects.requireNonNull(step.entries.get(key));
            entry.saying(request.key());
            if (request.kind() == Intent.Kind.TELL) {
                var finding = findings.get(key);
                if (finding != null && !entry.pin(finding)) throw new IllegalStateException("The Finding changed");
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

    /** The answer to a key that the sender used before. It never claims or sends anything again. */
    private static Answer<Intent> again(PlanLock.Step step, SendIntent known) {
        return switch (known.getState()) {
            case NOT_ATTEMPTED, FAILED ->
                known.getReason() == null
                        ? step.refuse(Reason.STALE)
                        : new Refused<>(Reason.NOT_ALLOWED, step.n(), List.of(), known.getReason());
            case SAVED, ATTEMPTING, CONFIRMED, UNCERTAIN -> new Done<>(step.n(), known.intent());
        };
    }

    /**
     * What the text can rest on beside the evidence of its Findings. For a text about Findings, the evidence says whose words
     * and whose code of the item it used. Every other text can rest on everything that its sender had looked at.
     */
    private static Set<String> restsOn(long workspaceId, long itemId, Send request) {
        Set<String> looked = request.looked();
        if (looked == null) return Set.of(Looked.unknown(workspaceId));
        if (request.covers().isEmpty()) return looked;
        return looked.stream()
                .filter(name -> !name.equals(Looked.item(itemId)) && !Looked.isCode(name))
                .collect(Collectors.toUnmodifiableSet());
    }

    /** The Findings that the text explains: those that the caller names, and those that earlier texts explained. */
    private static Set<UUID> findings(PlanLock.Step step, List<EntryKey> covers, Map<EntryKey, UUID> named) {
        Set<UUID> findings = new HashSet<>(named.values());
        for (EntryKey key : covers) {
            PlanEntry entry = step.entries.get(key);
            if (entry != null && entry.getFindingId() != null) findings.add(entry.getFindingId());
        }
        return findings;
    }

    /** What became of a key that a sender used before. Empty for a new key. */
    @Transactional
    public Optional<Answer<Intent>> repeated(long workspaceId, long itemId, String key) {
        locks.bind(workspaceId);
        if (intentRows
                .values(workspaceId, key)
                .filter(row -> row.getItemId() == itemId)
                .isEmpty()) return Optional.empty();
        PlanLock.Step step = locks.lock(workspaceId, itemId);
        // An erasure deleted the send before the lock. This call starts no new one: the sender reads the plan again.
        return Optional.of(intentRows
                .find(workspaceId, itemId, key)
                .map(known -> again(step, known))
                .orElseGet(() -> step.refuse(Reason.STALE)));
    }

    @Transactional(readOnly = true)
    public List<Intent> confirmed(long workspaceId, long itemId) {
        locks.bind(workspaceId);
        return intentRows.of(workspaceId, itemId).stream()
                .map(SendIntent::intent)
                .filter(intent -> intent.state() == Intent.State.CONFIRMED
                        && intent.receipt() != null
                        && intent.by().equals(Sessions.shared(itemId))
                        && intent.kind() == Intent.Kind.TELL
                        && !intent.covers().isEmpty())
                .toList();
    }

    /** Whether a text of the item waits for its end, or nobody knows yet whether it was sent. */
    @Transactional(readOnly = true)
    public boolean waits(long workspaceId, long itemId) {
        locks.bind(workspaceId);
        return intentRows.of(workspaceId, itemId).stream()
                .anyMatch(intent -> intent.open() || intent.getState() == Intent.State.UNCERTAIN);
    }

    /** Of how many texts in the workspace nobody knows yet whether they are on the work. */
    @Transactional(readOnly = true)
    public int countUncertain(long workspaceId) {
        locks.bind(workspaceId);
        return intentRows.countIn(workspaceId, Intent.State.UNCERTAIN);
    }

    /**
     * The saved send of a key, which is unique in the workspace. It takes no lock, so another step can change the send
     * right after. Use it to learn the item, and {@link #hold} to decide.
     */
    @Transactional(readOnly = true)
    public Optional<Saved> find(long workspaceId, String key) {
        locks.bind(workspaceId);
        return intentRows
                .values(workspaceId, key)
                .map(row -> new Saved(
                        row.getItemId(),
                        row.getKind(),
                        List.of(row.getCovers()).stream().map(EntryKey::parse).toList()));
    }

    /** The send as no other step changes it until the caller's transaction ends. Empty when an erasure deleted it. */
    @Transactional
    public Optional<Intent> hold(long workspaceId, long itemId, String key) {
        locks.lock(workspaceId, itemId);
        return intentRows.find(workspaceId, itemId, key).map(SendIntent::intent);
    }

    /** The answer to a sender whose text may not be sent now, with the news that it has not read. */
    @Transactional
    public Answer<Intent> notAllowed(long workspaceId, long itemId, Send request, String why) {
        PlanLock.Step step = locks.lock(workspaceId, itemId);
        return new Refused<>(Reason.NOT_ALLOWED, step.n(), step.since(request.by(), request.seen()), why);
    }

    /** Whether no text answers this thread yet: none waits, and none was sent or can have been sent. */
    @Transactional(readOnly = true)
    public boolean unanswered(long workspaceId, long itemId, String thread) {
        locks.bind(workspaceId);
        String ground = Touch.thread(thread);
        return intentRows.of(workspaceId, itemId).stream()
                .filter(intent -> intent.grounds().contains(ground))
                .allMatch(intent ->
                        intent.getState() == Intent.State.NOT_ATTEMPTED || intent.getState() == Intent.State.FAILED);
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
        if (!intent.wish() && step.unseen(intent).stream().anyMatch(one -> one.stops() == Stops.ALWAYS)) {
            boolean tried = intent.getState() == Intent.State.ATTEMPTING;
            return new Go(tried ? Start.STOPPED_AFTER_A_TRY : Start.STOPPED_BEFORE_A_TRY, intent.intent());
        }
        intent.state(Intent.State.ATTEMPTING);
        return new Go(Start.GO, intent.intent());
    }

    /**
     * The send ended before the tool was reached. Its entries are free again, with the reason, and the sender learns it.
     */
    @Transactional
    public long notAttempted(long workspaceId, long itemId, String key, String reason) {
        PlanLock.Step step = locks.lock(workspaceId, itemId);
        SendIntent intent = intentRows.find(workspaceId, itemId, key).orElse(null);
        if (intent == null || !intent.open()) {
            return step.n();
        }
        List<String> touches = touches(intent);
        end(step, intent, reason);
        return step.arrive(
                "ended:" + key,
                (intent.wish() ? intent.unwanted() + " is still there: " : "not sent: ") + reason,
                touches,
                Stops.ONCE,
                null);
    }

    /** The door of the tool refused a send that was just saved. The caller gets the reason as its answer. */
    @Transactional
    public Answer<Intent> refusedAtOnce(long workspaceId, long itemId, String key, String reason) {
        PlanLock.Step step = locks.lock(workspaceId, itemId);
        SendIntent intent = intentRows.find(workspaceId, itemId, key).orElseThrow();
        end(step, intent, reason);
        step.arrive("ended:" + key, "not sent: " + reason, touches(intent), Stops.NEVER, intent.getBy());
        return again(step, intent);
    }

    private static void end(PlanLock.Step step, SendIntent intent, String reason) {
        step.release(intent);
        intent.because(reason);
        giveReason(step, intent, reason);
    }

    private static void giveReason(PlanLock.Step step, SendIntent intent, String reason) {
        for (EntryKey covered : intent.covered()) {
            PlanEntry entry = step.entries.get(covered);
            if (entry != null && entry.getState() == Entry.State.PLANNED) {
                entry.reason(reason);
            }
        }
    }

    /**
     * The tool refused the send and wrote nothing. Its entries are free again, with the reason. A later look at the tool
     * can also prove this of a send that was uncertain.
     */
    @Transactional
    public long failed(long workspaceId, long itemId, String key, String reason) {
        PlanLock.Step step = locks.lock(workspaceId, itemId);
        SendIntent intent = intentRows.find(workspaceId, itemId, key).orElse(null);
        if (intent == null || !(intent.open() || intent.getState() == Intent.State.UNCERTAIN)) {
            return step.n();
        }
        step.release(intent);
        intent.failed(reason);
        giveReason(step, intent, reason);
        return step.arrive(
                "failed:" + key,
                (intent.wish() ? "the tool did not remove " + intent.unwanted() + ": " : "the tool refused the text: ")
                        + reason,
                touches(intent),
                Stops.ONCE,
                null);
    }

    /**
     * The sender stopped looking and nobody could prove what the try did. The entries stay held, because a second
     * comment is worse than a late one. After a restore of the database, the send can be saved without its try. A person who looks decides with {@link #settle}; a receipt that still arrives
     * decides it too.
     */
    @Transactional
    public long uncertain(long workspaceId, long itemId, String key) {
        PlanLock.Step step = locks.lock(workspaceId, itemId);
        SendIntent intent = intentRows.find(workspaceId, itemId, key).orElse(null);
        if (intent == null || !intent.open()) {
            return step.n();
        }
        intent.state(Intent.State.UNCERTAIN);
        for (EntryKey covered : intent.covered()) {
            PlanEntry entry = step.entries.get(covered);
            if (entry != null && key.equals(entry.getHeld())) {
                entry.unsure();
            }
        }
        return step.arrive(
                "uncertain:" + key,
                intent.wish()
                        ? "not proven that " + intent.unwanted() + " is gone"
                        : "not proven that the text was sent",
                touches(intent),
                Stops.ONCE,
                null);
    }

    /**
     * A person looked at the work and says whether the comment of an unproven send is there. The caller checks who may
     * say it. The first answer stays, because the session goes on with it. A removal that the author wanted is done when
     * the comment is not there.
     */
    @Transactional
    public long settle(long workspaceId, long itemId, String key, long person, boolean sent) {
        PlanLock.Step step = locks.lock(workspaceId, itemId);
        SendIntent intent = intentRows.find(workspaceId, itemId, key).orElse(null);
        if (intent == null || intent.getState() != Intent.State.UNCERTAIN) {
            return step.n();
        }
        intent.settled(person, clock.instant());
        if (sent != intent.wish()) {
            return confirm(step, key, "seen by a person", List.of());
        }
        step.release(intent);
        return step.arrive(
                "settled:" + key,
                intent.wish()
                        ? "a person saw that " + intent.unwanted() + " is still there"
                        : "a person saw that the text was not sent",
                touches(intent),
                Stops.ONCE,
                null);
    }

    /**
     * The tool confirmed the send. A result that changed meanwhile leaves the correction owed.
     *
     * @param missing the parts that the tool did not take. An entry that only such parts tell is free again
     */
    @Transactional
    public long receipt(long workspaceId, long itemId, String key, String nativeId, List<String> missing) {
        return confirm(locks.lock(workspaceId, itemId), key, nativeId, missing);
    }

    private long confirm(PlanLock.Step step, String key, String nativeId, List<String> missing) {
        SendIntent intent = intentRows.find(step.workspaceId, step.itemId, key).orElse(null);
        if (intent == null || intent.getState() == Intent.State.CONFIRMED) {
            return step.n();
        }
        boolean endedBefore =
                intent.getState() == Intent.State.NOT_ATTEMPTED || intent.getState() == Intent.State.FAILED;
        intent.confirmed(nativeId);
        List<String> touches = touches(intent);
        if (intent.wish()) {
            for (EntryKey covered : intent.covered()) {
                PlanEntry entry = step.entries.get(covered);
                if (entry == null) {
                    continue;
                }
                if (key.equals(entry.getHeld())) {
                    entry.said();
                }
                entry.tookBack();
                entry.owes(false);
            }
            return step.arrive("receipt:" + key, "removed: " + intent.unwanted(), touches, Stops.ONCE, null);
        }
        if (endedBefore) {
            // The tool was past the time in which a call can land, and it landed. The plan has moved on, so the
            // writer of the place removes what was sent.
            return step.arrive("receipt:" + key, "sent after all", touches, Stops.ALWAYS, null);
        }
        List<EntryKey> covers = intent.covered();
        List<List<String>> parts = intent.told();
        for (int i = 0; i < covers.size(); i++) {
            PlanEntry entry = step.entries.get(covers.get(i));
            if (entry == null || !key.equals(entry.getHeld())) {
                continue;
            }
            if (!parts.get(i).isEmpty() && missing.containsAll(parts.get(i))) {
                step.reopen(entry);
                if (entry.getState() == Entry.State.PLANNED) {
                    entry.reason("the tool did not take this part of the comment");
                }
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

    /** A purge waits for the caller's transaction, or the caller for the purge. Call it before any other lock. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void holdWorkspace(long workspaceId) {
        workspaces.holdActive(workspaceId);
    }

    /** Who said last whether a send about an entry is on the work. */
    @Transactional(readOnly = true)
    public Map<EntryKey, Settled> settled(long workspaceId, long itemId) {
        locks.bind(workspaceId);
        Map<EntryKey, Settled> last = new LinkedHashMap<>();
        for (SendIntent intent : intentRows.of(workspaceId, itemId)) {
            Instant at = intent.getSettledAt();
            if (at == null) {
                continue;
            }
            Settled settled = new Settled(intent.getSettledBy(), at);
            for (EntryKey key : intent.covered()) {
                last.merge(key, settled, (one, other) -> one.at().isAfter(other.at()) ? one : other);
            }
        }
        return last;
    }

    private static List<String> touches(SendIntent intent) {
        return intent.covered().stream().map(Touch::entry).toList();
    }
}
