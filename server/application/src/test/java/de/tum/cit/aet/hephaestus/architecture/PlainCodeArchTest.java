package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.connections.contract.EventAdmission;
import de.tum.cit.aet.hephaestus.practices.contract.Practices;
import de.tum.cit.aet.hephaestus.practices.contract.PresentPractice;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.InstantSource;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.chrono.IsoChronology;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.Formatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** Keeps the contracts and the rules of the modules free of a framework. */
class PlainCodeArchTest extends HephaestusArchitectureTest {
    private static final String[] HIDDEN = {
        "java.lang.Boolean.getBoolean",
        "java.lang.Integer.getInteger",
        "java.lang.Long.getLong",
        "java.lang.Math.random",
        "java.time.Instant.now",
        "java.time.ZoneId.systemDefault",
        "java.time.ZoneOffset.systemDefault",
        "java.time.chrono.IsoChronology.dateNow",
        "java.util.Collections.shuffle",
        "java.util.Locale.getDefault",
        "java.util.UUID.randomUUID"
    };

    /** The class that the compiler makes for a constant with a body. */
    private static final Class<?> BODY = ((Object) WithBodies.YES).getClass();

    @Test
    void shouldMakeContractsOfPlainValues() {
        assertThat(PlainCode.below("contract", classes).stream()
                        .flatMap(type -> PlainCode.contractProblems(type).stream()))
                .as("A contract carries ids, texts, numbers, times, lists, and records and enums of its own package."
                        + " Another answer than the expected one is a value too"
                        + " (docs/contributor/system-design.mdx § Module borders)")
                .isEmpty();
    }

    @Test
    void shouldOnlyCarryValuesFromTheSameContractOrItsDirectParent() {
        String root = Event.class.getPackageName();
        String tool = root + ".outline";
        assertThat(PlainCode.carries(tool, root)).isTrue();
        assertThat(PlainCode.carries(root, tool)).isFalse();
        assertThat(PlainCode.carries(tool, root + ".slack")).isFalse();
        assertThat(PlainCode.carries(tool, Practices.class.getPackageName())).isFalse();
        assertThat(PlainCode.carries(tool + ".other", root)).isFalse();
    }

    @Test
    void shouldKeepTheProvedConnectionOpaque() {
        assertThat(Event.Connection.class.getMethods()).isEmpty();
        var reference = new Event.Connection() {
            @Override
            public String toString() {
                return "private-proof";
            }
        };
        var event = new Event("gitlab", "note", 1L, Instant.EPOCH, "private-content", reference, null);
        assertThat(event.connection()).isSameAs(reference);
        assertThat(new EventAdmission.Answer.Later("private-content").toString())
                .doesNotContain("private-content");
        assertThat(event).hasToString("Event[tool=gitlab, name=note, workspaceId=1, receivedAt=1970-01-01T00:00:00Z]");
    }

    @Test
    void shouldKeepRulesFreeOfAFrameworkAClockAndChance() {
        assertThat(PlainCode.below("rules", classes).stream().flatMap(type -> PlainCode.ruleProblems(type).stream()))
                .as("A rule gets each value, also the time, from the class that calls it"
                        + " (docs/contributor/system-design.mdx § Module borders)")
                .isEmpty();
    }

    @Test
    void shouldFindTheFoldersOfEachModuleOnly() {
        var modules = PlainCode.below("spi", classes).stream()
                .map(JavaClass::getPackageName)
                .toList();
        assertThat(modules).contains("de.tum.cit.aet.hephaestus.reviews.spi");
        assertThat(modules)
                .as("a folder of a part of a module")
                .doesNotContain("de.tum.cit.aet.hephaestus.accounts.privacy.spi");
    }

    @Test
    void shouldRefuseEachThingThatIsNoPlainValue() {
        assertThat(contractProblems(Offer.class)).isEmpty();
        assertThat(contractProblems(Offer.Answer.class)).isEmpty();
        assertThat(contractProblems(Offer.State.class)).isEmpty();
        assertThat(contractProblems(WithBodies.class)).isEmpty();
        assertThat(contractProblems(BODY)).isEmpty();
        assertThat(contractProblems(Anyhow.class))
                .anyMatch(problem -> problem.endsWith("does not say what it carries"));
        assertThat(contractProblems(Inherited.class))
                .anyMatch(problem -> problem.endsWith("extends " + Supplier.class.getName()));
        assertThat(contractProblems(ABean.class))
                .anyMatch(problem -> problem.endsWith("is no interface, record or enum"));
        assertThat(contractProblems(AnEntity.class))
                .anyMatch(problem -> problem.endsWith("carries " + Workspace.class.getName()));
        assertThat(contractProblems(APage.class))
                .anyMatch(problem -> problem.endsWith("carries " + Page.class.getName()));
        assertThat(contractProblems(Json.class))
                .anyMatch(problem -> problem.endsWith("carries " + JsonNode.class.getName()));
        assertThat(contractProblems(Anything.class)).anyMatch(problem -> problem.endsWith("carries java.lang.Object"));
        assertThat(contractProblems(AnException.class))
                .anyMatch(problem -> problem.endsWith("answers with an exception"));
        assertThat(contractProblems(Annotated.class))
                .containsExactly(Annotated.class.getName() + " uses " + Component.class.getName());
    }

    @Test
    void shouldRefuseARuleThatAsksForTheTimeOrForChance() {
        assertThat(ruleProblems(ARule.class)).isEmpty();
        assertThat(ruleProblems(WithHiddenInputs.class))
                .extracting(problem -> problem.replaceAll(".* asks ", ""))
                .containsExactlyInAnyOrder(HIDDEN);
        assertThat(contractProblems(ReadsTheClock.class))
                .anyMatch(problem -> problem.endsWith("asks java.time.Instant.now"));
        assertThat(ruleProblems(WithContract.class))
                .as("the values of a contract are permitted, its calls are not")
                .containsExactly(WithContract.class.getName() + " uses " + Practices.class.getName());
        assertThat(ruleProblems(WithClock.class)).anyMatch(problem -> problem.endsWith("uses java.time.Clock"));
        assertThat(ruleProblems(WithSource.class))
                .anyMatch(problem -> problem.endsWith("uses java.time.InstantSource"));
        assertThat(ruleProblems(WithFormatter.class)).anyMatch(problem -> problem.endsWith("uses java.util.Formatter"));
        assertThat(ruleProblems(WithResource.class)).anyMatch(problem -> problem.endsWith("uses java.lang.Class"));
        assertThat(ruleProblems(WithRandom.class)).anyMatch(problem -> problem.endsWith("uses java.util.Random"));
        assertThat(ruleProblems(WithDate.class)).anyMatch(problem -> problem.endsWith("uses java.util.Date"));
        assertThat(ruleProblems(WithSystem.class)).anyMatch(problem -> problem.endsWith("uses java.lang.System"));
        assertThat(ruleProblems(WithDatabase.class))
                .anyMatch(problem -> problem.endsWith("uses " + JdbcClient.class.getName()));
        assertThat(ruleProblems(WithFile.class)).anyMatch(problem -> problem.endsWith("uses " + Files.class.getName()));
        assertThat(ruleProblems(ABean.class))
                .anyMatch(problem -> problem.endsWith("uses " + Component.class.getName()));
    }

    enum WithBodies {
        YES {
            @Override
            boolean isFinal() {
                return true;
            }
        },
        NO {
            @Override
            boolean isFinal() {
                return false;
            }
        };

        abstract boolean isFinal();

        @Override
        public String toString() {
            return "an answer";
        }
    }

    interface Anyhow {
        List<?> all();
    }

    interface Inherited extends Supplier<Object> {}

    interface Offer {
        Map<Long, Answer> answers(Set<Long> ids, @Nullable Instant since);

        record Answer(long id, @Nullable String text, State state) {}

        enum State {
            OPEN,
            DONE
        }
    }

    @Component
    private static final class ABean {}

    interface AnEntity {
        List<Workspace> all();
    }

    interface APage {
        Page<String> page(int number);
    }

    private record Json(JsonNode body) {}

    private record Anything(Object body) {}

    interface AnException {
        void call() throws IOException;
    }

    @Component
    interface Annotated {
        void call();
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class ARule {
        static boolean isLate(Instant due, Instant now, List<String> reasons) {
            if (reasons.size() > 9) throw new RuntimeException("too many reasons");
            return due.isBefore(now) && reasons.stream().noneMatch(String::isBlank);
        }

        static String text(Offer.State state, List<String> reasons) {
            return switch (state) {
                case OPEN -> "open: " + String.join(", ", reasons);
                case DONE -> reasons.stream().sorted(Comparator.reverseOrder()).collect(Collectors.joining());
            };
        }
    }

    @SuppressWarnings({"unused", "JavaTimeDefaultTimeZone"}) // Read by ArchUnit only.
    private static final class WithHiddenInputs {
        static List<Object> all(List<String> names) {
            Collections.shuffle(names);
            return List.of(
                    Instant.now(),
                    IsoChronology.INSTANCE.dateNow(),
                    ZoneId.systemDefault(),
                    ZoneOffset.systemDefault(),
                    Boolean.getBoolean("a"),
                    Integer.getInteger("a"),
                    Long.getLong("a"),
                    Math.random(),
                    Locale.getDefault(),
                    UUID.randomUUID());
        }
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class WithContract {
        static boolean isUnknown(Practices versions, PresentPractice practice) {
            return versions.practices(1, Set.of(practice.id())).isEmpty();
        }
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private record ReadsTheClock(Instant at) {
        static ReadsTheClock now() {
            return new ReadsTheClock(Instant.now());
        }
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class WithClock {
        static boolean isLate(Instant due, Clock clock) {
            return due.isBefore(clock.instant());
        }
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class WithSource {
        static boolean isLate(Instant due, InstantSource source) {
            return due.isBefore(source.instant());
        }
    }

    @SuppressWarnings({"unused", "DefaultCharset"}) // Read by ArchUnit only.
    private static final class WithFormatter {
        static void write(String name) throws IOException {
            new Formatter(name).close();
        }
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class WithResource {
        static boolean isThere(String name) {
            return String.class.getResource(name) != null;
        }
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class WithRandom {
        static int next(Random random) {
            return random.nextInt();
        }
    }

    @SuppressWarnings({"unused", "JavaUtilDate"}) // Read by ArchUnit only.
    private static final class WithDate {
        static long time() {
            return new Date().getTime();
        }
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class WithSystem {
        static boolean isSet(String name) {
            return System.getenv(name) != null;
        }
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class WithDatabase {
        static int close(JdbcClient database) {
            return database.sql("closeAll").update();
        }
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class WithFile {
        static boolean isThere(String name) {
            return Files.exists(Path.of(name));
        }
    }

    private static List<String> contractProblems(Class<?> type) {
        return PlainCode.contractProblems(type(type));
    }

    private static List<String> ruleProblems(Class<?> type) {
        return PlainCode.ruleProblems(type(type));
    }

    private static JavaClass type(Class<?> type) {
        return classesWithTests.get(type);
    }
}
