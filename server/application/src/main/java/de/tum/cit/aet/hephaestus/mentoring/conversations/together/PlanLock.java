package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import de.tum.cit.aet.hephaestus.context.entities.items.contract.WorkItems;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Answer.Reason;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Answer.Refused;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * The lock of an item's number, and the rules that hold under it. Each step on a feedback plan takes it first, so two
 * steps on one item never run at the same time.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class PlanLock {
    static final String PERSONAL_SESSION_ENDED = "the personal session ended";
    static final String STARTED_REVIEW = "review started";
    static final String ENDED_REVIEW = "review ended";
    static final String COMPLETED_REVIEW = "completed review";
    /** They stop no send. The shared session and the personal sessions with an open entry learn them. */
    private static final Set<String> WAKING = Set.of(STARTED_REVIEW, COMPLETED_REVIEW, ENDED_REVIEW);

    /** The reasons for which {@link Step#changed} closes an entry. */
    private static final Set<String> NOT_THERE = Arrays.stream(Problem.State.values())
            .filter(state -> state != Problem.State.OPEN)
            .map(PlanLock::name)
            .collect(Collectors.toSet());

    private final OwnerScope owners;
    private final WorkItems items;
    private final ItemNumberRepository numbers;
    private final ItemNewsRepository newsRows;
    private final FeedbackDeliveryProblemRepository problemRows;
    private final FeedbackDeliveryRepository entryRows;
    private final SendIntentRepository intentRows;
    private final EndedSessionRepository endedRows;
    private final QuietTimes quietTimes;
    private final Clock clock;
    private final ApplicationEventPublisher events;

    /** The rows of a plan open only to a transaction of their workspace. Without it a read finds nothing. */
    void bind(long workspaceId) {
        owners.keepWorkspaceJob(workspaceId);
    }

    /** Take the lock and read the plan. The caller holds the transaction, and the lock ends with it. */
    Step lock(long workspaceId, long itemId) {
        bind(workspaceId);
        return new Step(numbers.lock(workspaceId, itemId).orElseGet(() -> start(workspaceId, itemId)));
    }

    /** For an end that a session still reports after a purge deleted the plan. It must not start the plan again. */
    Optional<Step> lockExisting(long workspaceId, long itemId) {
        bind(workspaceId);
        return numbers.lock(workspaceId, itemId).map(Step::new);
    }

    /** The first step on an item. Two first steps at the same time make one number, and the second waits for the first. */
    private ItemNumber start(long workspaceId, long itemId) {
        if (items.kinds(workspaceId, Set.of(itemId)).isEmpty()) {
            throw new IllegalArgumentException("The workspace has no such item.");
        }
        numbers.start(workspaceId, itemId);
        return numbers.lock(workspaceId, itemId).orElseThrow();
    }

    /**
     * The news that a session has not read. Its own news is not news to it. What happens in private is news to nobody
     * else, also not that it happened.
     */
    List<News> unread(long workspaceId, long itemId, String by, long seen) {
        return newsRows.after(workspaceId, itemId, seen).stream()
                .map(ItemNews::news)
                .filter(news -> !by.equals(news.by()))
                .filter(news -> news.touches().stream().noneMatch(Touch::isPrivate))
                .toList();
    }

    static String writerOf(long workspaceId, long itemId, FeedbackDelivery entry) {
        return entry.place() == Place.WORK
                ? Sessions.shared(itemId)
                : Objects.requireNonNull(People.personal(workspaceId, entry.person()));
    }

    static Set<String> touchesOf(
            Map<EntryKey, FeedbackDelivery> entries, List<EntryKey> covers, List<String> dependsOn) {
        Set<String> touches = new LinkedHashSet<>();
        touches.add(Touch.REVISION);
        touches.addAll(dependsOn);
        for (EntryKey key : covers) {
            if (entries.containsKey(key)) {
                touches.add(Touch.entry(key));
                touches.add(Touch.problem(key.problem()));
                touches.add(Touch.quiet(key.person()));
            }
        }
        return touches;
    }

    /** One item under the lock of its number. */
    final class Step {
        final ItemNumber head;
        final long workspaceId;
        final long itemId;
        final Map<UUID, FeedbackDeliveryProblem> problems = new LinkedHashMap<>();
        final Map<EntryKey, FeedbackDelivery> entries = new LinkedHashMap<>();
        final Set<String> gone;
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

        /** A provider decision and its wake share the plan lock and the commit. */
        void observed(
                SessionWoken wake, SessionDeliveries.Input input, String what, List<String> touches, Stops stops) {
            var known = newsRows.observed(workspaceId, itemId, wake.cause());
            if (known.isPresent()) {
                var old = known.orElseThrow();
                if (!wake.id().equals(old.getDeliveryId()) || !input.equals(old.getDelivery())) {
                    throw new IllegalStateException("A session event used the same cause with different content");
                }
                return;
            }
            var row = new ItemNews(workspaceId, itemId, head.raise(), wake.cause(), what, touches, stops, null);
            row.route(wake.id(), input);
            newsRows.save(row);
            // A deleted message stops no send. A session that was told it drops its copy at once.
            if ((stops != Stops.NEVER || input.removed()) && !gone.contains(Sessions.shared(itemId)))
                events.publishEvent(wake);
        }

        /** Record a piece of news. The same id a second time changes nothing and returns the first number. */
        long arrive(String id, String what, List<String> touches, Stops stops, @Nullable String by) {
            Long known = arrived(id);
            if (known != null) {
                return known;
            }
            long n = head.raise();
            newsRows.save(new ItemNews(workspaceId, itemId, n, id, what, touches, stops, by));
            if (stops != Stops.NEVER || WAKING.contains(what)) {
                wake(id, what, touches, by);
            }
            return n;
        }

        /** Known only, so it stops no send, and the shared session learns it now. */
        long tellWork(String id, String what, List<String> touches) {
            Long known = arrived(id);
            if (known != null) {
                return known;
            }
            long n = arrive(id, what, touches, Stops.NEVER, null);
            wake(id, what, touches, null);
            return n;
        }

        /**
         * News that can stop a send, and the start, the results and the end of a review, wake the sessions that they concern. Other news waits
         * until a session looks, unless {@link #tellWork} brings it. All of it concerns the shared session.
         */
        private void wake(String id, String what, List<String> touches, @Nullable String by) {
            Set<String> sessions = new LinkedHashSet<>();
            sessions.add(Sessions.shared(itemId));
            for (FeedbackDelivery entry : entries.values()) {
                String personal = People.personal(workspaceId, entry.person());
                boolean concerned = WAKING.contains(what)
                        ? entry.place() == Place.PRIVATE && entry.getState() == Entry.State.PLANNED && !strength(entry)
                        : touches.contains(Touch.problem(entry.problemId()));
                if (personal != null && concerned) {
                    sessions.add(personal);
                }
            }
            for (String session : sessions) {
                if (!session.equals(by) && !gone.contains(session) && woken.add(session)) {
                    events.publishEvent(SessionWoken.from(workspaceId, session, id, clock.instant(), null));
                }
            }
        }

        <T> Answer<T> refuse(Reason reason) {
            return new Refused<>(reason, n(), List.of());
        }

        String writerOf(FeedbackDelivery entry) {
            return PlanLock.writerOf(workspaceId, itemId, entry);
        }

        Set<String> touchesOf(List<EntryKey> covers, List<String> dependsOn) {
            return PlanLock.touchesOf(entries, covers, dependsOn);
        }

        List<News> since(String by, long seen) {
            return unread(workspaceId, itemId, by, seen);
        }

        List<News> unseen(String by, long seen, Set<String> touches) {
            return since(by, seen).stream()
                    .filter(news -> news.touches().stream().anyMatch(touches::contains))
                    .toList();
        }

        List<News> unseen(SendIntent intent) {
            return unseen(intent.getBy(), intent.getSeen(), touchesOf(intent.covered(), intent.grounds()));
        }

        void plan(FeedbackDeliveryProblem problem, List<ItemPlans.Told> people) {
            for (ItemPlans.Told told : people) {
                String person = told.person();
                for (Place place : told.onWork() ? List.of(Place.WORK, Place.PRIVATE) : List.of(Place.PRIVATE)) {
                    EntryKey key = new EntryKey(problem.problemId(), person, place);
                    String personal = People.personal(workspaceId, person);
                    if (entries.containsKey(key) || (place == Place.PRIVATE && personal == null)) {
                        continue;
                    }
                    FeedbackDelivery entry = new FeedbackDelivery(workspaceId, itemId, key);
                    if (place == Place.PRIVATE && gone.contains(personal)) {
                        entry.close(PERSONAL_SESSION_ENDED);
                    }
                    entries.put(key, entryRows.save(entry));
                }
            }
        }

        /** Somebody whom the problem was not about before. Whoever knows it in one place is not told in the other. */
        void planNew(FeedbackDeliveryProblem problem, List<ItemPlans.Told> people) {
            Set<String> known = entries.keySet().stream()
                    .filter(key -> key.problem().equals(problem.problemId()))
                    .map(EntryKey::person)
                    .collect(Collectors.toSet());
            plan(
                    problem,
                    people.stream()
                            .filter(told -> !known.contains(told.person()))
                            .toList());
        }

        /** It is there again. What was closed because it was not there, or was taken back, is told again. */
        void returned(FeedbackDeliveryProblem problem) {
            for (FeedbackDelivery entry : entries.values()) {
                if (!entry.problemId().equals(problem.problemId())) continue;
                boolean closed = entry.getState() == Entry.State.CLOSED
                        && entry.getReason() != null
                        && NOT_THERE.contains(entry.getReason());
                // Whoever had the comment removed does not get a second one.
                boolean takenBack = entry.getState() == Entry.State.SAID
                        && entry.isTookBack()
                        && arrived("removed:" + entry.getReceipt()) == null;
                if (!closed && !takenBack) continue;
                if (entry.place() == Place.PRIVATE && gone.contains(writerOf(entry))) {
                    entry.close(PERSONAL_SESSION_ENDED);
                } else {
                    entry.again();
                }
            }
        }

        void changed(FeedbackDeliveryProblem problem) {
            for (FeedbackDelivery entry : entries.values()) {
                if (entry.problemId().equals(problem.problemId())) changed(problem, entry);
            }
        }

        void changed(FeedbackDeliveryProblem problem, FeedbackDelivery entry) {
            if (entry.getState() == Entry.State.PLANNED && problem.getState() != Problem.State.OPEN) {
                entry.close(name(problem.getState()));
            } else if (entry.getState() == Entry.State.SAID
                    && !entry.isTookBack()
                    && problem.getState().owesWords()) {
                // Nobody reads a comment that is gone, so it owes no words.
                entry.owes(true);
            } else if (entry.getState() == Entry.State.SAYING && entry.place() == Place.WORK) {
                SendIntent intent = entry.getHeld() == null
                        ? null
                        : intentRows.find(workspaceId, itemId, entry.getHeld()).orElse(null);
                if (intent != null && intent.wish()) {
                    // The comment can stay, and then it is wrong.
                    entry.owes(true);
                } else if (intent != null && intent.getState() == Intent.State.SAVED) {
                    release(intent);
                }
            }
        }

        void release(SendIntent intent) {
            intent.state(Intent.State.NOT_ATTEMPTED);
            for (EntryKey key : intent.covered()) {
                FeedbackDelivery entry = entries.get(key);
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
        FeedbackDelivery otherPlace(FeedbackDelivery entry) {
            return entries.get(new EntryKey(
                    entry.problemId(), entry.person(), entry.place() == Place.WORK ? Place.PRIVATE : Place.WORK));
        }

        boolean serious(FeedbackDelivery entry) {
            FeedbackDeliveryProblem problem = problems.get(entry.problemId());
            return problem != null && problem.isSerious();
        }

        boolean strength(FeedbackDelivery entry) {
            FeedbackDeliveryProblem problem = problems.get(entry.problemId());
            return problem != null && problem.isStrength();
        }

        /** Whether a text about these points would tell something done well and nothing else. */
        boolean onlyNewStrengths(List<EntryKey> keys) {
            return !keys.isEmpty()
                    && keys.stream().allMatch(key -> {
                        FeedbackDelivery entry = entries.get(key);
                        return entry != null && entry.getState() == Entry.State.PLANNED && strength(entry);
                    });
        }

        <T> Answer<T> strengthAlone() {
            return new Refused<>(
                    Reason.NOT_ALLOWED,
                    n(),
                    List.of(),
                    "Something done well never starts a text. Say it beside another point, or not at all.");
        }

        boolean staysOnTheWork(FeedbackDelivery entry) {
            return entry.place() == Place.WORK && serious(entry);
        }

        /** What waits because its person wants quiet. Something serious does not wait. */
        boolean waitsForQuiet(FeedbackDelivery entry) {
            Long account = entry.getAccountId();
            return account != null
                    && !serious(entry)
                    && quietTimes.until(workspaceId, account, clock.instant()) != null;
        }

        /** A public comment makes an unsolicited private reminder unnecessary. */
        void claim(FeedbackDelivery entry) {
            FeedbackDelivery other = otherPlace(entry);
            if (other != null && other.getState() == Entry.State.PLANNED && other.place() == Place.PRIVATE) {
                other.closeElsewhere();
            }
        }

        /** The text of an entry never came. The point is free again, in both places. */
        void reopen(FeedbackDelivery entry) {
            FeedbackDelivery other = otherPlace(entry);
            FeedbackDeliveryProblem problem = problems.get(entry.problemId());
            boolean toldThere =
                    other != null && (other.getState() == Entry.State.SAYING || other.getState() == Entry.State.SAID);
            if (problem == null || problem.getState() != Problem.State.OPEN) {
                entry.close(problem == null ? null : name(problem.getState()));
            } else if (toldThere && entry.place() == Place.PRIVATE) {
                entry.closeElsewhere();
            } else {
                entry.plan();
            }
            freeAgain(other);
        }

        void freeAgain(@Nullable FeedbackDelivery entry) {
            if (entry == null || !entry.isElsewhere()) {
                return;
            }
            FeedbackDeliveryProblem problem = problems.get(entry.problemId());
            boolean open = problem != null && problem.getState() == Problem.State.OPEN;
            boolean personalSessionGone = entry.place() == Place.PRIVATE && gone.contains(writerOf(entry));
            if (open && !personalSessionGone) {
                entry.freeAgain(true, null);
            } else if (personalSessionGone) {
                entry.freeAgain(false, PERSONAL_SESSION_ENDED);
            } else {
                entry.freeAgain(false, problem == null ? null : name(problem.getState()));
            }
        }

        void tell(FeedbackDelivery entry, Intent.Kind kind, String nativeId, long decidedAt) {
            FeedbackDeliveryProblem problem = problems.get(entry.problemId());
            String result = Touch.problem(entry.problemId());
            // The result changed again after this text was decided: the correction is still owed.
            boolean later = (problem == null || problem.getState().owesWords())
                    && newsRows.after(workspaceId, itemId, decidedAt).stream()
                            .map(ItemNews::news)
                            .anyMatch(news -> news.stops() == Stops.ALWAYS
                                    && news.touches().contains(result));
            if (kind == Intent.Kind.TAKE_BACK) {
                entry.tookBack();
            } else {
                entry.receipt(nativeId, clock.instant());
            }
            entry.owes(later);
        }
    }

    private static String name(Problem.State state) {
        return state.name().toLowerCase(Locale.ROOT);
    }
}
