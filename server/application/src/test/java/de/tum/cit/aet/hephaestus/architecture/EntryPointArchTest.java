package de.tum.cit.aet.hephaestus.architecture;

import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaCodeUnitAccess;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.util.FileSystemUtils;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Scheduler;
import reactor.core.scheduler.Schedulers;
import reactor.util.retry.Retry;

/**
 * Each concept has one way in. A type named {@code *Intake}, {@code *Ingress}, {@code *Scheduler} or {@code *Driver}
 * outside the provider adapters can introduce another entry point. A method with {@code @Scheduled} can bypass
 * the domain scheduler. The lists in {@code entry-points.txt} and {@code domain-schedules.txt} identify
 * the reviewed entry points and schedules.
 */
class EntryPointArchTest extends HephaestusArchitectureTest {
    private static final Pattern ENTRY_POINT = Pattern.compile(".*(?:Intake|Ingress|Scheduler|Driver)");

    /** The code of the providers and their families translates a provider's own doors. The neutral ports do not. */
    private static final Pattern ADAPTER = Pattern.compile(
            Pattern.quote(BASE_PACKAGE) + "\\.[a-z]+\\.(?:integrations\\.[a-z]+|scm|chat|docs|submission)(?:\\..*)?");

    private static final List<String> DOMAIN_MODULES = List.of(
            "practices",
            "ai.job",
            "reviews.calibration",
            "mentoring",
            "reviews",
            "operations.productfeedback",
            "operations.usage");

    /** The conversation runtime and the Slack adapter live with the Mentor. Their jobs serve a run or a provider. */
    private static final Pattern NOT_DOMAIN =
            Pattern.compile("mentoring\\.(?:conversation\\.(?:turn|web)|integrations\\.slack)\\..*");

    @Test
    void shouldAddNoNewEntryPointOrScheduler() {
        LegacyBoundaryBaseline.assertMatches(
                "entry-points",
                entryPoints(classes),
                "Use the existing entry point or scheduler and remove the line of a type you deleted");
    }

    @Test
    void shouldAddNoNewDomainSchedule() {
        LegacyBoundaryBaseline.assertMatches(
                "domain-schedules",
                schedules(classes),
                "Schedule work through an existing job and remove the line of a method you deleted");
    }

    @Test
    void shouldFindAnEntryPointAndAScheduleButNotAnAdapterOrAWorker() {
        var fixtures = new ClassFileImporter().importClasses(ReviewIntake.class, Worker.class, Sweeps.class);
        assertThat(entryPoints(fixtures)).containsExactly(ReviewIntake.class.getName());
        assertThat(ADAPTER.matcher(BASE_PACKAGE + ".mentoring.integrations.slack.webhook")
                        .matches())
                .isTrue();
        assertThat(ADAPTER.matcher(BASE_PACKAGE + ".connections.inbox").matches())
                .isFalse();
        assertThat(ADAPTER.matcher(BASE_PACKAGE + ".accounts.identity").matches())
                .isFalse();
        assertThat(scheduled(fixtures)).containsExactly(Sweeps.class.getName() + ".sweep");
        assertThat(List.of(
                        "mentoring.conversation.turn.Sweeps.sweep",
                        "mentoring.integrations.slack.Sweeps.sweep",
                        "mentoring.NewSweeps.sweep"))
                .filteredOn(EntryPointArchTest::inDomain)
                .containsExactly("mentoring.NewSweeps.sweep");
    }

    @Test
    void shouldAddNoDirectFileAccessTimerOrThreadOwner() {
        LegacyBoundaryBaseline.assertMatches(
                "files-and-timers",
                resources(classes),
                "Use the existing owner and remove the entry when its last use goes away");
    }

    private static Set<String> resources(JavaClasses types) {
        var uses = new TreeSet<String>();
        for (var type : types) {
            for (var call : type.getCodeUnitAccessesFromSelf()) {
                String owner = call.getTargetOwner().getName();
                String name = call.getName();
                if (opensFile(call) || passesFile(call)) uses.add("disk " + type.getName());
                if (startsTimer(owner, name) || startsReactorTimer(call)) uses.add("timer " + type.getName());
                if (startsThread(owner, name)) uses.add("thread " + type.getName());
                if (owner.equals("java.util.concurrent.CompletableFuture")
                        && name.endsWith("Async")
                        && call.getTarget().getRawParameterTypes().stream()
                                .anyMatch(p -> p.isEquivalentTo(Executor.class))) {
                    uses.add("async " + type.getName());
                }
            }
        }
        return uses;
    }

    // A Path can also be a name inside an archive. Only count access to the file system.
    private static boolean opensFile(JavaCodeUnitAccess<?> call) {
        String name = call.getName();
        return switch (call.getTargetOwner().getName()) {
            case "java.nio.file.Files",
                    "java.io.File",
                    "java.nio.file.spi.FileSystemProvider",
                    "org.apache.commons.io.FileUtils" -> true;
            case "java.nio.file.Path" -> name.equals("toRealPath") || name.equals("toFile") || name.equals("register");
            case "java.nio.channels.FileChannel", "java.nio.channels.AsynchronousFileChannel" -> name.equals("open");
            // Constructors that take the file name as a String.
            case "java.io.FileInputStream",
                    "java.io.FileOutputStream",
                    "java.io.FileReader",
                    "java.io.FileWriter",
                    "java.io.RandomAccessFile",
                    "java.io.PrintWriter",
                    "java.io.PrintStream",
                    "java.util.Formatter",
                    "java.util.zip.ZipFile",
                    "java.util.jar.JarFile",
                    "org.springframework.core.io.FileSystemResource" ->
                name.equals("<init>")
                        && call.getTarget().getRawParameterTypes().stream()
                                .findFirst()
                                .map(p -> p.isEquivalentTo(String.class))
                                .orElse(false);
            default -> false;
        };
    }

    /** A library that gets a File or a Path, such as {@code FileSystemUtils}, reads or writes it for the caller. */
    private static boolean passesFile(JavaCodeUnitAccess<?> call) {
        String owner = call.getTargetOwner().getName();
        // Path and PathMatcher only compare names.
        return !owner.startsWith(BASE_PACKAGE)
                && !owner.startsWith("java.nio.file.Path")
                && call.getTarget().getRawParameterTypes().stream()
                        .anyMatch(p -> p.isEquivalentTo(File.class) || p.isEquivalentTo(Path.class));
    }

    /** A Reactor operator or retry policy with a Duration runs on a timer. {@code block(Duration)} only waits. */
    private static boolean startsReactorTimer(JavaCodeUnitAccess<?> call) {
        String owner = call.getTargetOwner().getName();
        return (owner.startsWith("reactor.core.publisher.") || owner.startsWith("reactor.util.retry."))
                && !call.getName().startsWith("block")
                && call.getTarget().getRawParameterTypes().stream().anyMatch(p -> p.isEquivalentTo(Duration.class));
    }

    private static boolean startsTimer(String owner, String name) {
        return switch (owner) {
            case "java.util.Timer",
                    "java.util.concurrent.ScheduledThreadPoolExecutor",
                    "org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler",
                    "org.springframework.scheduling.concurrent.SimpleAsyncTaskScheduler" ->
                name.equals("<init>") || name.startsWith("schedule");
            case "java.util.concurrent.ScheduledExecutorService", "org.springframework.scheduling.TaskScheduler" ->
                name.startsWith("schedule");
            case "org.springframework.scheduling.config.ScheduledTaskRegistrar" ->
                name.startsWith("add")
                        || name.startsWith("schedule")
                        || (name.startsWith("set") && name.endsWith("Tasks"));
            case "org.springframework.boot.task.ThreadPoolTaskSchedulerBuilder" -> name.equals("build");
            case "java.util.concurrent.Executors" -> name.startsWith("new") && name.contains("Scheduled");
            case "java.util.concurrent.CompletableFuture" ->
                name.equals("delayedExecutor") || name.equals("orTimeout") || name.equals("completeOnTimeout");
            default -> false;
        };
    }

    private static boolean startsThread(String owner, String name) {
        return switch (owner) {
            case "java.lang.Thread" ->
                name.equals("<init>") || name.equals("start") || name.equals("startVirtualThread");
            case "java.lang.Thread$Builder",
                    "java.lang.Thread$Builder$OfPlatform",
                    "java.lang.Thread$Builder$OfVirtual" ->
                name.equals("start") || name.equals("unstarted") || name.equals("factory");
            case "java.util.concurrent.Executors" -> name.startsWith("new") && !name.contains("Scheduled");
            case "java.util.concurrent.ThreadPoolExecutor",
                    "java.util.concurrent.ForkJoinPool",
                    "org.springframework.core.task.SimpleAsyncTaskExecutor",
                    "org.springframework.core.task.VirtualThreadTaskExecutor",
                    "org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor",
                    "org.apache.tomcat.util.threads.VirtualThreadExecutor" -> name.equals("<init>");
            case "reactor.core.scheduler.Schedulers" -> name.startsWith("new");
            default -> false;
        };
    }

    @Test
    void shouldFindEachFormOfDirectUse() {
        var fixtures = new ClassFileImporter()
                .importClasses(
                        NamedFile.class,
                        LibraryFile.class,
                        ExecutorTimer.class,
                        ReactorSource.class,
                        ReactorOperator.class,
                        ReactorRetry.class,
                        VirtualThread.class,
                        ReactorThread.class,
                        GivenExecutor.class,
                        NoUse.class);
        assertThat(resources(fixtures))
                .containsExactlyInAnyOrder(
                        "disk " + NamedFile.class.getName(),
                        "disk " + LibraryFile.class.getName(),
                        "timer " + ExecutorTimer.class.getName(),
                        "timer " + ReactorSource.class.getName(),
                        "timer " + ReactorOperator.class.getName(),
                        "timer " + ReactorRetry.class.getName(),
                        "thread " + VirtualThread.class.getName(),
                        "thread " + ReactorThread.class.getName(),
                        "async " + GivenExecutor.class.getName());
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class NamedFile {
        InputStream open(String path) throws IOException {
            return new FileInputStream(path);
        }
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class LibraryFile {
        void delete(Path path) throws IOException {
            FileSystemUtils.deleteRecursively(path);
        }
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class ExecutorTimer {
        void start(ScheduledExecutorService timer, Runnable task) {
            var _ = timer.schedule(task, 1, TimeUnit.SECONDS);
        }
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class ReactorSource {
        Mono<Long> later() {
            return Mono.delay(Duration.ofSeconds(1));
        }
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class ReactorOperator {
        Flux<String> limit(Flux<String> values) {
            return values.timeout(Duration.ofSeconds(1));
        }
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class ReactorRetry {
        Retry policy() {
            return Retry.backoff(1, Duration.ofSeconds(1));
        }
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class VirtualThread {
        void start(Runnable task) {
            var _ = Thread.startVirtualThread(task);
        }
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class ReactorThread {
        Scheduler own() {
            return Schedulers.newSingle("fixture");
        }
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class GivenExecutor {
        void run(Runnable task, Executor executor) {
            var _ = CompletableFuture.runAsync(task, executor);
        }
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class NoUse {
        @Nullable
        String waitFor(Mono<String> value, Path path) {
            var _ = path.resolve(path);
            return value.block(Duration.ofSeconds(1));
        }
    }

    private static List<String> entryPoints(JavaClasses types) {
        return types.stream()
                .filter(type -> !type.isAnonymousClass()
                        && ENTRY_POINT.matcher(type.getSimpleName()).matches())
                .filter(type -> !ADAPTER.matcher(type.getPackageName()).matches())
                .map(JavaClass::getName)
                .sorted()
                .toList();
    }

    private static List<String> schedules(JavaClasses types) {
        return scheduled(types).stream()
                .filter(method -> inDomain(method.substring(BASE_PACKAGE.length() + 1)))
                .toList();
    }

    private static boolean inDomain(String method) {
        return DOMAIN_MODULES.stream().anyMatch(module -> method.startsWith(module + "."))
                && !NOT_DOMAIN.matcher(method).matches();
    }

    private static List<String> scheduled(JavaClasses types) {
        return types.stream()
                .flatMap(type -> type.getMethods().stream())
                .filter(method -> method.isAnnotatedWith(Scheduled.class))
                .map(method -> method.getOwner().getName() + "." + method.getName())
                .sorted()
                .toList();
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class ReviewIntake {}

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class Worker {}

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class Sweeps {
        @Scheduled(fixedDelay = 1000)
        void sweep() {}
    }
}
