package de.tum.cit.aet.hephaestus.connections.inbox;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnBackgroundWork;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.InstallationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.InstallationWork;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.context.SmartLifecycle;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * The threads that claim and handle this server's provider events ({@link ProviderEventConsumer#claimAndHandle}). An
 * idle claimer looks again when this server queues an event ({@link ProviderEventNotifications}), and at least every
 * {@link #IDLE_POLL}.
 */
@Slf4j
@Component
@ConditionalOnServerRole
@ConditionalOnBackgroundWork
public class ProviderEventClaimers implements SmartLifecycle {

    /** How long an idle claimer waits for a notification before it looks again. */
    static final Duration IDLE_POLL = Duration.ofSeconds(5);

    /** How long a stopping server waits for running handlers before it interrupts them. */
    public static final Duration SHUTDOWN_WAIT = Duration.ofSeconds(10);

    /** The part of {@link #SHUTDOWN_WAIT} that an interrupted claimer has to stop its handler and give its lease back. */
    static final Duration SHUTDOWN_RELEASE = Duration.ofSeconds(4);

    private final OrganizationJobs organizations;
    private final ProviderEventConsumer consumer;
    private final int count;
    private final Object idle = new Object();
    private final AtomicBoolean running = new AtomicBoolean();
    private final List<Thread> claimers = new CopyOnWriteArrayList<>();

    ProviderEventClaimers(
            ProviderEventConsumer consumer,
            ProviderEventNotifications notifications,
            ProviderEventConsumerProperties properties,
            OrganizationJobs organizations) {
        this.organizations = organizations;
        this.consumer = consumer;
        this.count = properties.concurrency();
        notifications.subscribe(this::wake);
    }

    @Override
    public void start() {
        if (!running.compareAndSet(false, true)) return;
        claimers.clear();
        for (int i = 0; i < count; i++) {
            claimers.add(Thread.ofPlatform().name("provider-event-claimer-" + i).start(this::claimLoop));
        }
    }

    @Override
    public void stop() {
        if (!running.compareAndSet(true, false)) return;
        consumer.stopping();
        wake();
        // A handler gets the first part of the wait to end. Then its claimer is interrupted and gets the rest to stop
        // it and give its lease back, before the context closes the pool that the release needs.
        long deadline = System.nanoTime() + SHUTDOWN_WAIT.toNanos();
        long interruptAt = deadline - SHUTDOWN_RELEASE.toNanos();
        try {
            for (Thread claimer : claimers) {
                if (!claimer.join(Duration.ofNanos(Math.max(1, interruptAt - System.nanoTime())))) claimer.interrupt();
            }
            for (Thread claimer : claimers) {
                claimer.join(Duration.ofNanos(Math.max(1, deadline - System.nanoTime())));
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }

    /** The claimer threads that are alive. */
    int alive() {
        return (int) claimers.stream().filter(Thread::isAlive).count();
    }

    private void wake() {
        synchronized (idle) {
            idle.notifyAll();
        }
    }

    /** One pool per server. PostgreSQL counts workspace leases across all pools. */
    static final class Slots {
        private final int count;
        private final ProviderEventHandlerResolver resolver;
        private ProviderEventStore.Scan scan = new ProviderEventStore.Scan();
        private final Map<String, Integer> running = new HashMap<>();
        private final Map<String, Set<String>> served = new HashMap<>();
        private Optional<String> previous = Optional.empty();

        Slots(int count, ProviderEventHandlerResolver resolver) {
            this.resolver = resolver;
            this.count = count;
        }

        synchronized Optional<ProviderEventStore.Assignment> claim(ProviderEventStore store, Duration lease) {
            if (count == 0) return Optional.empty();
            String fullProvider = running.entrySet().stream()
                    .filter(entry -> entry.getValue() >= count - 1)
                    .map(Map.Entry::getKey)
                    .findFirst()
                    .orElse("");
            Optional<ProviderEventStore.Assignment> assignment;
            try {
                assignment = store.claim(
                        lease,
                        resolver.claimableKeys(),
                        new ProviderEventStore.Turn(Math.max(1, count / 4), fullProvider, previous, served),
                        scan);
                scan.nextClaim();
            } catch (RuntimeException failure) {
                // A failed commit also rolls back every key resolved in this batch.
                scan = new ProviderEventStore.Scan();
                throw failure;
            }
            assignment.ifPresent(next -> {
                running.merge(next.provider(), 1, Integer::sum);
                if (count == 1) previous = Optional.of(next.provider());
                // A new round includes every provider considered for this slot. A reserved slot cannot
                // restart the excluded provider's round. A single slot considers one provider at a time.
                if (next.newRound()) {
                    if (count > 1) served.keySet().removeIf(provider -> !provider.equals(fullProvider));
                    served.remove(next.provider());
                }
                served.computeIfAbsent(next.provider(), provider -> new HashSet<>())
                        .add(next.provider() + ":"
                                + Objects.requireNonNullElse(next.event().workspaceId(), 0L));
            });
            return assignment;
        }

        synchronized void finished(ProviderEventStore.Assignment assignment) {
            running.computeIfPresent(assignment.provider(), (provider, n) -> n == 1 ? null : n - 1);
        }
    }

    @InstallationJob("The inbox runs each pass for pending installations and then for each active organization.")
    @Scheduled(fixedDelayString = "PT30S", initialDelayString = "PT30S")
    @WorkspaceAgnostic("Each organization reclaims its own leases")
    public void reap() {
        InstallationWork.bind().run(consumer::reap);
        for (var organization : organizations.active()) organization.bind().run(consumer::reap);
    }

    @InstallationJob("The inbox runs each pass for pending installations and then for each active organization.")
    @Scheduled(fixedDelayString = "PT1H", initialDelayString = "PT5M")
    @SchedulerLock(name = "provider-event-retention", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
    @WorkspaceAgnostic("Retention visits each organization and the installation queue separately")
    public void deleteEnded() {
        InstallationWork.bind().run(consumer::deleteEnded);
        for (var organization : organizations.all()) organization.bind().run(consumer::deleteEnded);
    }

    private boolean claimRound() {
        boolean handled = InstallationWork.bind().call(consumer::claimAndHandle);
        for (var organization : organizations.active()) {
            if (!running.get()) break;
            handled |= organization.bind().call(consumer::claimAndHandle);
        }
        return handled;
    }

    private void claimLoop() {
        while (running.get()) {
            try {
                if (claimRound()) continue;
            } catch (RuntimeException unavailable) {
                log.warn(
                        "Could not poll the provider inbox: error.type={}",
                        unavailable.getClass().getName());
            }
            synchronized (idle) {
                if (!running.get()) return;
                try {
                    idle.wait(IDLE_POLL.toMillis());
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }
}
