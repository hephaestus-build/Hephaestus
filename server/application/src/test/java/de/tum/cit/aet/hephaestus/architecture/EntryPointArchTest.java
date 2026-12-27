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
import java.util.List;
import java.util.Scanner;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.annotation.Schedules;

/**
 * Each concept has one way in. A type named {@code *Intake}, {@code *Ingress}, {@code *Scheduler} or {@code *Driver}
 * outside the provider adapters can introduce another entry point. A method with {@code @Scheduled} can bypass
 * the domain scheduler. The lists in {@code entry-points.txt} and {@code domain-schedules.txt} identify
 * the reviewed entry points and schedules.
 */
class EntryPointArchTest extends HephaestusArchitectureTest {
    private static final Pattern ENTRY_POINT = Pattern.compile(".*(?:Intake|Ingress|Scheduler|Driver)");

    /** The code of the providers and their families translates a provider's own doors. The neutral ports do not. */
    private static final Pattern ADAPTER = Pattern.compile(Pattern.quote(BASE_PACKAGE)
            + "\\.[a-z]+\\.(?:provider\\.[a-z]+|scm|slack|outline|figma|apollon|chat|docs|submission)(?:\\..*)?");

    private static final List<String> DOMAIN_MODULES = List.of(
            "practices",
            "agentruns.job",
            "calibration",
            "mentor",
            "reviews",
            "operations.productfeedback",
            "operations.usage");

    /**
     * The conversation runtime and the Slack adapter live with the Mentor. Their jobs serve a run or a provider. The
     * streams of a review only keep their own open requests alive.
     */
    private static final Pattern NOT_DOMAIN =
            Pattern.compile("(?:mentor\\.(?:conversation\\.(?:turn|web)|slack)|reviews\\.review\\.live)\\..*");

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
        assertThat(ADAPTER.matcher(BASE_PACKAGE + ".mentor.slack.webhook").matches())
                .isTrue();
        assertThat(ADAPTER.matcher(BASE_PACKAGE + ".connections.inbox").matches())
                .isFalse();
        assertThat(ADAPTER.matcher(BASE_PACKAGE + ".accounts.identity").matches())
                .isFalse();
        assertThat(scheduled(fixtures)).containsExactly(Sweeps.class.getName() + ".sweep");
        assertThat(List.of(
                        "mentor.conversation.turn.Sweeps.sweep", "mentor.slack.Sweeps.sweep", "mentor.NewSweeps.sweep"))
                .filteredOn(EntryPointArchTest::inDomain)
                .containsExactly("mentor.NewSweeps.sweep");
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
        for (String method : scheduled(types)) uses.add("schedule " + method);
        for (var type : types) {
            for (var call : type.getCodeUnitAccessesFromSelf()) {
                String owner = call.getTargetOwner().getName();
                String name = call.getName();
                if (opensFile(call)) uses.add("disk " + type.getName());
                if (startsTimer(owner, name)) uses.add("timer " + type.getName());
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
                    "java.util.Scanner" ->
                name.equals("<init>")
                        && call.getTarget().getRawParameterTypes().stream()
                                .findFirst()
                                .map(p -> p.isEquivalentTo(File.class)
                                        || p.isEquivalentTo(Path.class)
                                        || (p.isEquivalentTo(String.class)
                                                && !call.getTargetOwner().isEquivalentTo(Scanner.class)))
                                .orElse(false);
            default -> false;
        };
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
            default -> false;
        };
    }

    @Test
    void shouldFindPathStreamsAndTimersOutsideScheduledMethods() {
        var fixtures = new ClassFileImporter().importClasses(DirectAccess.class);
        String owner = DirectAccess.class.getName();
        assertThat(resources(fixtures))
                .containsExactlyInAnyOrder("disk " + owner, "timer " + owner, "thread " + owner, "async " + owner);
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class DirectAccess {
        InputStream open(String path) throws IOException {
            return new FileInputStream(path);
        }

        void start(ScheduledExecutorService timer, Runnable task) {
            var _ = timer.schedule(task, 1, TimeUnit.SECONDS);
            var _ = Thread.startVirtualThread(task);
            var _ = CompletableFuture.runAsync(task, timer);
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
                .filter(method ->
                        method.isMetaAnnotatedWith(Scheduled.class) || method.isAnnotatedWith(Schedules.class))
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
