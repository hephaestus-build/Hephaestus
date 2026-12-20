package de.tum.cit.aet.hephaestus.architecture;

import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Each concept has one way in. A type named {@code *Intake}, {@code *Ingress}, {@code *Scheduler} or {@code *Driver}
 * outside the provider adapters can introduce another entry point. A method with {@code @Scheduled} can bypass
 * the domain scheduler. The lists in {@code entry-points.txt} and {@code domain-schedules.txt} identify
 * the reviewed entry points and schedules.
 */
class EntryPointArchTest extends HephaestusArchitectureTest {
    private static final Pattern ENTRY_POINT = Pattern.compile(".*(?:Intake|Ingress|Scheduler|Driver)");

    /** The provider adapters translate a provider's own doors; the kernel {@code integration.core} is not one. */
    private static final Pattern ADAPTER = Pattern.compile(Pattern.quote(BASE_PACKAGE)
            + "(?:\\.[a-z]+)?\\.integration\\.(?!(?:core|identity)(?:\\.|$))[a-z]+(?:\\..*)?");

    private static final List<String> DOMAIN_MODULES = List.of(
            "practices",
            "agentruns.job",
            "agentruns.practices",
            "calibration",
            "mentor",
            "reviews",
            "delivery.practices",
            "workspaces.practices",
            "operations.productfeedback",
            "operations.practices.usage",
            "operations.conversation.support");

    /** Agent code that the ten-owner move brought into the Mentor. The rule covers its jobs, as before the move. */
    private static final Pattern AGENT_RUNTIME = Pattern.compile("mentor\\.agent\\.(?!job\\.).*");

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
        assertThat(ADAPTER.matcher(BASE_PACKAGE + ".integration.slack.webhook").matches())
                .isTrue();
        assertThat(ADAPTER.matcher(BASE_PACKAGE + ".integration.core.consumer").matches())
                .isFalse();
        assertThat(ADAPTER.matcher(BASE_PACKAGE + ".connections.integration.identity")
                        .matches())
                .isFalse();
        assertThat(scheduled(fixtures)).containsExactly(Sweeps.class.getName() + ".sweep");
        assertThat(List.of("mentor.agent.job.Sweeps.sweep", "mentor.agent.NewSweeps.sweep", "mentor.NewSweeps.sweep"))
                .filteredOn(EntryPointArchTest::inDomain)
                .containsExactly("mentor.agent.job.Sweeps.sweep", "mentor.NewSweeps.sweep");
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
                && !AGENT_RUNTIME.matcher(method).matches();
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
