package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaMethod;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * A scheduled job is known by its lock name, which ShedLock stores in the {@code shedlock} table, and by its trigger,
 * which an operator reads from the chart and the runbook. The package move changes neither. The pinned file lists
 * each job as it stood before the move, keyed by simple class name and method because the package is the only thing
 * that moves. Delete it, with this class, when the vertical move series has merged.
 */
class PilotScheduleKeysTest extends HephaestusArchitectureTest {

    private static final String ROOT = "de.tum.cit.aet.hephaestus.";

    @Test
    void shouldKeepEveryLockNameAndTriggerWhenAJobMovesToAnotherPackage() throws IOException {
        List<String> expected = pinned();
        List<String> actual = scheduledJobs();

        assertThat(actual)
                .as("the jobs of the accounts and operations modules, with their lock names and triggers")
                .containsExactlyInAnyOrderElementsOf(expected);
    }

    private static List<String> scheduledJobs() {
        var keys = new ArrayList<String>();
        for (JavaClass type : classes) {
            if (isPilot(type)) {
                for (JavaMethod method : type.getMethods()) {
                    if (method.isAnnotatedWith(Scheduled.class)) {
                        keys.add(key(type, method));
                    }
                }
            }
        }
        return keys;
    }

    private static boolean isPilot(JavaClass type) {
        String name = type.getPackageName() + ".";
        return name.startsWith(ROOT + "accounts.") || name.startsWith(ROOT + "operations.");
    }

    // The fields and their order follow the pinned file: trigger attributes first, then the lock.
    private static String key(JavaClass type, JavaMethod method) {
        Scheduled schedule = method.getAnnotationOfType(Scheduled.class);
        var parts = new ArrayList<String>();
        add(parts, "cron", schedule.cron());
        add(parts, "fixedDelayString", schedule.fixedDelayString());
        add(parts, "fixedRateString", schedule.fixedRateString());
        add(parts, "initialDelayString", schedule.initialDelayString());
        add(parts, "fixedDelay", schedule.fixedDelay() < 0 ? "" : Long.toString(schedule.fixedDelay()));
        add(parts, "fixedRate", schedule.fixedRate() < 0 ? "" : Long.toString(schedule.fixedRate()));
        add(parts, "initialDelay", schedule.initialDelay() < 0 ? "" : Long.toString(schedule.initialDelay()));
        add(parts, "zone", schedule.zone());
        String lock = method.tryGetAnnotationOfType(SchedulerLock.class)
                .map(held ->
                        "lock=" + held.name() + " atMost=" + held.lockAtMostFor() + " atLeast=" + held.lockAtLeastFor())
                .orElse("lock=none");
        return type.getSimpleName() + "#" + method.getName() + " " + String.join(" ", parts) + " " + lock;
    }

    private static void add(List<String> parts, String name, String value) {
        if (!value.isEmpty()) {
            parts.add(name + "=" + value);
        }
    }

    private static List<String> pinned() throws IOException {
        return new ClassPathResource("architecture/pilot-schedule-keys.txt")
                .getContentAsString(StandardCharsets.UTF_8)
                .lines()
                .filter(line -> !line.isBlank())
                .toList();
    }
}
