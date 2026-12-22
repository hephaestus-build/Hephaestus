package de.tum.cit.aet.hephaestus.platform.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.Application;
import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.spring.ExtendedLockConfigurationExtractor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.MethodIntrospector;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.classreading.MetadataReader;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.support.ScheduledMethodRunnable;
import org.springframework.util.ClassUtils;

/**
 * Two server replicas share one database. Every {@code @Scheduled} method either takes a ShedLock, so that only one
 * replica runs it at a time, or is listed below with the reason it is safe on every replica. Every lock holds for a
 * floor below its ceiling, on a method that Spring can proxy. The rules read only the compiled classes and the lock
 * configuration, so they run with the architecture tests in pull request CI.
 * {@link ScheduledWorkAcrossReplicasIntegrationTest} proves the locks between two contexts.
 */
@Tag("architecture")
class ScheduledJobLockTest {

    /**
     * Jobs that run on every replica on purpose. ROW: the job claims or locks its rows, so a second pass finds
     * nothing to do. LOCAL: the job acts only on this process's memory, gauges or streams.
     */
    private static final Map<String, String> UNLOCKED = Map.ofEntries(
            Map.entry("AgentRunSampler#sample", "LOCAL"),
            Map.entry("ReviewModelToolChoiceGauge#sample", "LOCAL"),
            Map.entry("ActionExecutor#runDue", "ROW"),
            Map.entry("RestoreChecks#runDue", "ROW"),
            Map.entry("ActionBacklogSampler#sample", "LOCAL"),
            Map.entry("UnknownCostSampler#sample", "LOCAL"),
            Map.entry("ProviderEventConsumer#reap", "ROW"),
            Map.entry("ProviderEventBacklogSampler#sample", "LOCAL"),
            Map.entry("WalArchiveMonitor#sample", "LOCAL"),
            Map.entry("MaintenanceBarrierMonitor#sample", "LOCAL"),
            Map.entry("BackupScheduleMonitor#sample", "LOCAL"),
            Map.entry("DatabaseSizeMonitor#sample", "LOCAL"),
            Map.entry("OverduePublicationMeter#measure", "LOCAL"),
            Map.entry("RepositoryReadersMeter#measure", "LOCAL"),
            Map.entry("WorkspaceErasureOverdueMeter#measure", "LOCAL"),
            Map.entry("ClosedWorkspaceOwnersMeter#measure", "LOCAL"),
            Map.entry("FeedbackDeliveryFreshness#sample", "LOCAL"),
            Map.entry("AgentRunReaper#reap", "ROW"),
            Map.entry("ConversationTurnQueueSampler#sample", "LOCAL"),
            Map.entry("ConversationRetentionSweeper#sampleDeadlineMargin", "LOCAL"),
            Map.entry("ConversationLiveHub#heartbeat", "LOCAL"),
            Map.entry("ContributorService#evictContributorsCache", "LOCAL"),
            Map.entry("ReleaseCheckService#poll", "LOCAL"),
            Map.entry("GitHubAppSubscriptionMonitor#check", "LOCAL"),
            Map.entry("ReleaseHistory#report", "ROW"),
            Map.entry("CredentialRotationService#rotateBatch", "ROW"),
            Map.entry("SyncJobService#refreshLeases", "LOCAL"),
            Map.entry("SyncJobService#flushBufferedProgress", "LOCAL"),
            Map.entry("SyncJobZombieSweeper#hourlySweep", "ROW"),
            Map.entry("SyncEventHub#sendHeartbeats", "LOCAL"),
            Map.entry("OutlineRateLimitTracker#evictStaleEntries", "LOCAL"),
            Map.entry("ScopedRateLimitTracker#evictStaleEntries", "LOCAL"),
            Map.entry("GitLabRateLimitTracker#evictStaleEntries", "LOCAL"),
            Map.entry("SlackRateLimitTracker#evictStaleEntries", "LOCAL"),
            Map.entry("ConversationFeedbackTtlSweeper#sweep", "ROW"),
            Map.entry("MentorReviewPass#run", "ROW"),
            Map.entry("MentorReviewRunner#tick", "ROW"),
            Map.entry("MentorReviewWaiting#sample", "LOCAL"),
            Map.entry("FilingService#fileDue", "ROW"),
            Map.entry("FilingService#measureWaiting", "LOCAL"),
            Map.entry("RoutingService#routeAnswered", "ROW"),
            Map.entry("PublicUsagePolicyService#refreshLastKnownAllowed", "LOCAL"));

    // Compared as text: URL.equals resolves host names.
    private static final String MAIN_CLASSES = Application.class
            .getProtectionDomain()
            .getCodeSource()
            .getLocation()
            .toExternalForm();

    @Test
    void shouldLockOrJustifyEveryScheduledJob() {
        Map<String, Method> jobs = scheduledJobs();
        List<String> unclassified = jobs.entrySet().stream()
                .filter(job -> !job.getValue().isAnnotationPresent(SchedulerLock.class))
                .map(Map.Entry::getKey)
                .filter(id -> !UNLOCKED.containsKey(id))
                .sorted()
                .toList();
        List<String> stale = UNLOCKED.keySet().stream()
                .filter(id -> !jobs.containsKey(id) || jobs.get(id).isAnnotationPresent(SchedulerLock.class))
                .sorted()
                .toList();
        Map<String, Long> lockNames = jobs.values().stream()
                .map(method -> method.getAnnotation(SchedulerLock.class))
                .filter(Objects::nonNull)
                .collect(Collectors.groupingBy(SchedulerLock::name, Collectors.counting()));

        assertThat(unclassified)
                .as("scheduled jobs with neither a lock nor a reason")
                .isEmpty();
        assertThat(stale)
                .as("reasons for jobs that no longer exist or now hold a lock")
                .isEmpty();
        assertThat(lockNames)
                .as("lock names shared by two jobs")
                .allSatisfy((name, count) -> assertThat(count).isOne());
    }

    /**
     * ShedLock's method proxy refuses a locked method that returns a primitive: each call then throws
     * {@code LockingNotSupportedException} before the method runs. A locked method returns nothing. A caller that needs
     * a result calls the unlocked method that the locked one delegates to.
     */
    @Test
    void shouldLockOnlyMethodsThatReturnNothing() {
        List<String> returning = annotatedMethods(SchedulerLock.class).entrySet().stream()
                .filter(method -> method.getValue().getReturnType() != void.class)
                .map(Map.Entry::getKey)
                .sorted()
                .toList();

        assertThat(returning).as("@SchedulerLock methods that return a value").isEmpty();
    }

    /**
     * A floor keeps the lock held past a fast run, so a second replica whose timer fires a moment later skips the pass.
     * ShedLock's default floor is zero. Spring's proxy skips a private, static or final method, which then runs with no
     * lock, and it cannot subclass a final class.
     */
    @Test
    void shouldBoundEveryLockAndKeepItsMethodProxiable() {
        Map<String, Method> locked = annotatedMethods(SchedulerLock.class);

        assertThat(locked).isNotEmpty();
        assertThat(lockViolations(locked)).isEmpty();
    }

    @Test
    void shouldAcceptABoundedLockOnAProxiableMethod() {
        assertThat(lockViolations(fixtures(Bounded.class))).isEmpty();
    }

    @Test
    void shouldReportEachLockThatHasNoUsableBounds() {
        assertThat(lockViolations(fixtures(Unbounded.class)))
                .containsOnly(
                        entry("Unbounded#withoutFloor", List.of("floor PT0S is under one second")),
                        entry("Unbounded#zeroFloor", List.of("floor PT0S is under one second")),
                        entry("Unbounded#floorAtCeiling", List.of("floor PT1M is not below the ceiling PT1M")),
                        entry("Unbounded#boundFromProperty", List.of("a lock duration comes from a property")));
    }

    @Test
    void shouldReportEachLockThatSpringCannotApply() {
        Map<String, Method> unproxiable = new HashMap<>(fixtures(Unproxiable.class));
        unproxiable.putAll(fixtures(FinalClass.class));

        assertThat(lockViolations(unproxiable))
                .containsOnly(
                        entry("Unproxiable#finalMethod", List.of("the method is final")),
                        entry("Unproxiable#privateMethod", List.of("the method is private")),
                        entry("Unproxiable#staticMethod", List.of("the method is static")),
                        entry("FinalClass#run", List.of("the class is final")));
    }

    /**
     * Why each of the locked methods breaks the contract, read through the extractor that {@link ShedLockConfig}
     * configures, so an omitted duration takes the application's default. A duration from a property is refused: its
     * value is known only where the application binds it, and this rule cannot see it there.
     */
    private static Map<String, List<String>> lockViolations(Map<String, Method> locked) {
        try (var context = new AnnotationConfigApplicationContext()) {
            context.registerBean(DataSource.class, () -> mock(DataSource.class));
            context.register(ShedLockConfig.class);
            context.refresh();
            var extractor = context.getBean(ExtendedLockConfigurationExtractor.class);

            Map<String, List<String>> violations = new TreeMap<>();
            locked.forEach((id, method) -> {
                List<String> reasons = new ArrayList<>();
                int modifiers = method.getModifiers();
                if (Modifier.isPrivate(modifiers)) reasons.add("the method is private");
                if (Modifier.isStatic(modifiers)) reasons.add("the method is static");
                if (Modifier.isFinal(modifiers)) reasons.add("the method is final");
                if (Modifier.isFinal(method.getDeclaringClass().getModifiers())) reasons.add("the class is final");
                SchedulerLock lock = method.getAnnotation(SchedulerLock.class);
                if ((lock.lockAtLeastFor() + lock.lockAtMostFor()).contains("${")) {
                    reasons.add("a lock duration comes from a property");
                } else {
                    LockConfiguration bounds = extractor
                            .getLockConfiguration(new ScheduledMethodRunnable(new Object(), method))
                            .orElseThrow();
                    Duration floor = bounds.getLockAtLeastFor();
                    Duration ceiling = bounds.getLockAtMostFor();
                    if (floor.compareTo(Duration.ofSeconds(1)) < 0) {
                        reasons.add("floor " + floor + " is under one second");
                    } else if (floor.compareTo(ceiling) >= 0) {
                        reasons.add("floor " + floor + " is not below the ceiling " + ceiling);
                    }
                }
                if (!reasons.isEmpty()) violations.put(id, reasons);
            });
            return violations;
        }
    }

    private static Map<String, Method> fixtures(Class<?> type) {
        return Arrays.stream(type.getDeclaredMethods())
                .filter(method -> method.isAnnotationPresent(SchedulerLock.class))
                .collect(Collectors.toMap(method -> type.getSimpleName() + "#" + method.getName(), method -> method));
    }

    // The fixtures are no @Component: integration contexts scan the test tree, and would register them.

    static class Bounded {
        @SchedulerLock(name = "fixture-bounded", lockAtMostFor = "PT1M", lockAtLeastFor = "PT1S")
        void run() {}
    }

    static class Unbounded {
        @SchedulerLock(name = "fixture-without-floor", lockAtMostFor = "PT1M")
        void withoutFloor() {}

        @SchedulerLock(name = "fixture-zero-floor", lockAtMostFor = "PT1M", lockAtLeastFor = "PT0S")
        void zeroFloor() {}

        @SchedulerLock(name = "fixture-floor-at-ceiling", lockAtMostFor = "PT1M", lockAtLeastFor = "PT1M")
        void floorAtCeiling() {}

        @SchedulerLock(name = "fixture-property", lockAtMostFor = "PT1M", lockAtLeastFor = "${fixture.floor:PT1S}")
        void boundFromProperty() {}
    }

    static class Unproxiable {
        @SchedulerLock(name = "fixture-final", lockAtMostFor = "PT1M", lockAtLeastFor = "PT1S")
        final void finalMethod() {}

        @SchedulerLock(name = "fixture-private", lockAtMostFor = "PT1M", lockAtLeastFor = "PT1S")
        @SuppressWarnings("UnusedMethod") // The rule reads it by reflection, and refuses it for being private.
        private void privateMethod() {}

        @SchedulerLock(name = "fixture-static", lockAtMostFor = "PT1M", lockAtLeastFor = "PT1S")
        static void staticMethod() {}
    }

    static final class FinalClass {
        @SchedulerLock(name = "fixture-final-class", lockAtMostFor = "PT1M", lockAtLeastFor = "PT1S")
        void run() {}
    }

    /** Every {@code @Scheduled} method of the application's own classes, by class and method name. */
    static Map<String, Method> scheduledJobs() {
        return annotatedMethods(Scheduled.class);
    }

    /** Every method of the application's own classes that carries the annotation, by class and method name. */
    private static Map<String, Method> annotatedMethods(Class<? extends Annotation> annotation) {
        // Overridden rather than filtered: the default check also drops beans whose conditions this profile turns off.
        var scanner = new ClassPathScanningCandidateComponentProvider(false) {
            @Override
            protected boolean isCandidateComponent(MetadataReader reader) {
                return reader.getAnnotationMetadata().hasAnnotatedMethods(annotation.getName());
            }
        };
        Map<String, Method> jobs = new HashMap<>();
        for (var candidate : scanner.findCandidateComponents(Application.class.getPackageName())) {
            Class<?> type = ClassUtils.resolveClassName(Objects.requireNonNull(candidate.getBeanClassName()), null);
            var location = type.getProtectionDomain().getCodeSource().getLocation();
            if (!MAIN_CLASSES.equals(location.toExternalForm())) {
                continue;
            }
            MethodIntrospector.selectMethods(type, (MethodIntrospector.MetadataLookup<Boolean>)
                            method -> AnnotatedElementUtils.hasAnnotation(method, annotation) ? Boolean.TRUE : null)
                    .keySet()
                    .forEach(method -> jobs.put(type.getSimpleName() + "#" + method.getName(), method));
        }
        return jobs;
    }
}
