package de.tum.cit.aet.hephaestus.architecture;

import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** The scope of the rules for the Mentor's own code, which {@code moved-mentor-packages.txt} narrows (ADR 0188). */
class MentoringModulesTest extends HephaestusArchitectureTest {
    private static final Set<String> ARRIVED = LegacyBoundaryBaseline.listed("moved-mentor-packages");

    /** The packages below the Mentor that the rules covered before the move. */
    private static final Set<String> COVERED_BEFORE = Set.of(
            "adapter",
            "checkin",
            "contact",
            "context",
            "metrics",
            "relationship",
            "relationship.metrics",
            "review.team",
            "runtime",
            "spi");

    @Test
    void shouldHoldEveryPackageOfTheMentorExceptTheListedOnes() {
        assertThat(COVERED_BEFORE).allMatch(name -> holds("mentor." + name));
        assertThat(names(JavaClass::getPackageName).stream().filter(name -> !MentoringModules.holds(name)))
                .isNotEmpty()
                .allMatch(name -> ARRIVED.stream()
                        .map(arrived -> BASE_PACKAGE + "." + arrived)
                        .anyMatch(arrived -> name.equals(arrived) || name.startsWith(arrived + ".")));
    }

    @Test
    void shouldHoldANewPackageOfTheMentor() {
        assertThat(holds("mentor.unheard")).isTrue();
        assertThat(holds("mentor.slacks")).isTrue();
        assertThat(holds("mentor.slack.unheard")).isFalse();
        assertThat(holds("mentoring")).isFalse();
    }

    @Test
    void shouldListOnlyPackagesAndClassesThatExist() {
        assertThat(MentoringModules.withoutCode(ARRIVED, names(JavaClass::getName)))
                .isEmpty();
        assertThat(MentoringModules.withoutCode(
                        Set.of("mentor.slack", "mentor.gone", "mentor.review.Gone"), names(JavaClass::getName)))
                .containsExactly("mentor.gone", "mentor.review.Gone");
    }

    private static boolean holds(String name) {
        return MentoringModules.holds(BASE_PACKAGE + "." + name);
    }

    private static Set<String> names(Function<JavaClass, String> name) {
        return classes.stream()
                .map(name)
                .filter(found -> found.equals(BASE_PACKAGE + ".mentor") || found.startsWith(BASE_PACKAGE + ".mentor."))
                .collect(Collectors.toSet());
    }
}
