package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.work.scm.events.RepositoryRef;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * The shared, thread-safe recorder of application events. {@link BaseIntegrationTest} imports it once, so tests reuse
 * one Spring context instead of each declaring (and forking a context for) their own listener. It records every event
 * from any thread (testing.mdx § Flaky tests); {@code SharedEventRecorderConventionTest} keeps it the only recorder.
 *
 * <p>Every read names an id that the test owns, because tests run beside each other and an earlier
 * test's work can still publish (testing.mdx § Flaky tests).
 *
 * <p>It has no order among the other listeners of an event. When an earlier listener throws, the multicaster stops and
 * the recorder does not see the event.
 */
@Component
public class SharedEventRecorder {

    private final Queue<Recorded> events = new ConcurrentLinkedQueue<>();

    /**
     * @param number its place among the events of this application, from 1
     * @param test the test on whose thread the event was published
     */
    private record Recorded(long number, Object event, String test) {}

    private final AtomicLong published = new AtomicLong();

    /** For each running test, the last event before the first one that it reads. */
    private final Map<String, Long> starts = new ConcurrentHashMap<>();

    @EventListener
    void onEvent(Object event) {
        events.add(new Recorded(published.incrementAndGet(), event, CurrentTest.id()));
    }

    /**
     * The running test reads what is recorded from now on. The record forgets each event from before the start of every
     * running test: an event can hold a whole request or a whole item, and the application lives as long as the run.
     */
    void testStarts() {
        starts.keySet().removeIf(test -> !CurrentTest.runs(test));
        starts.putIfAbsent(CurrentTest.id(), published.get());
        long oldest = Collections.min(starts.values());
        events.removeIf(recorded -> recorded.number() <= oldest);
    }

    /** The recorded events of the type whose {@code owner} is {@code ownedId}, in the order they arrived. */
    public <T> List<T> of(Class<T> type, Function<? super T, ? extends @Nullable Object> owner, Object ownedId) {
        return stream(type, owner, ownedId).toList();
    }

    /** The recorded events of the type whose {@code owner} is {@code ownedId}, in the order they arrived. */
    public <T> Stream<T> stream(Class<T> type, Function<? super T, ? extends @Nullable Object> owner, Object ownedId) {
        Objects.requireNonNull(ownedId, "an owned id");
        long start = starts.getOrDefault(CurrentTest.id(), 0L);
        return events.stream()
                .filter(recorded -> recorded.number() > start)
                .filter(recorded -> type.isInstance(recorded.event()))
                .filter(recorded -> owns(recorded, owner.apply(type.cast(recorded.event())), ownedId))
                .map(recorded -> type.cast(recorded.event()));
    }

    /** The recorded SCM events of the type in the repository with this database id, in the order they arrived. */
    public <T extends ScmDomainEvent.ContextualEvent> List<T> inRepository(Class<T> type, Long repositoryId) {
        return of(type, SharedEventRecorder::repositoryId, repositoryId);
    }

    /**
     * From now on, the running test reads only what is recorded after this call. The tests that run beside it still read
     * their own events.
     */
    public void clear() {
        starts.put(CurrentTest.id(), published.get());
    }

    private static @Nullable Long repositoryId(ScmDomainEvent.ContextualEvent event) {
        RepositoryRef repository = event.context().repository();
        return repository == null ? null : repository.id();
    }

    /**
     * A missing key, or a key of another class than the id, would never match and would make every absence check
     * pass, so both throw. Both checks need a recorded event of the type: with none, there is nothing to match. An event
     * of another test may lack the key: it cannot be the one that this test asks for.
     */
    private static boolean owns(Recorded recorded, @Nullable Object owner, Object ownedId) {
        if (owner == null) {
            if (!recorded.test().equals(CurrentTest.id())) return false;
            throw new IllegalArgumentException(
                    "A recorded event has no value for this key, so the key cannot scope it");
        }
        if (owner.getClass() != ownedId.getClass()) {
            throw new IllegalArgumentException(
                    "An event's owner is a " + owner.getClass().getSimpleName() + ", and the owned id is a "
                            + ownedId.getClass().getSimpleName());
        }
        return ownedId.equals(owner);
    }
}
