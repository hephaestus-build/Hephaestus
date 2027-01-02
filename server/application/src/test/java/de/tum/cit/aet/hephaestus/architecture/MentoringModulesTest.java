package de.tum.cit.aet.hephaestus.architecture;

import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * The scope of the rules for the Mentor's own code, which {@code moved-mentoring-packages.txt} and the package of the
 * privacy adapters narrow (ADR 0188).
 */
class MentoringModulesTest extends HephaestusArchitectureTest {
    private static final Set<String> ARRIVED = LegacyBoundaryBaseline.listed("moved-mentoring-packages");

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
    void shouldHoldEveryPackageOfTheMentorExceptTheListedOnesThePrivacyAdaptersAndTheNamedTools() {
        assertThat(COVERED_BEFORE).allMatch(name -> holds("mentoring." + name));
        assertThat(names(JavaClass::getPackageName).stream().filter(name -> !MentoringModules.holds(name)))
                .isNotEmpty()
                .allMatch(name -> Stream.of(ARRIVED, Set.of(MentoringModules.PRIVACY), MentoringModules.INTEGRATIONS)
                        .flatMap(Set::stream)
                        .map(skipped -> BASE_PACKAGE + "." + skipped)
                        .anyMatch(skipped -> name.equals(skipped) || name.startsWith(skipped + ".")));
    }

    @Test
    void shouldHoldANewPackageOfTheMentor() {
        assertThat(holds("plans.definitions")).isTrue();
        assertThat(holds("mentoring.conversations.settings")).isTrue();
        assertThat(holds("mentoring.unheard")).isTrue();
        assertThat(holds("mentoring.integrations.unheard")).isTrue();
        assertThat(holds("mentoring.integrations.slackfeed")).isTrue();
        assertThat(holds("mentoring.slack")).isTrue();
        assertThat(holds("mentoring.integrations.slack.unheard")).isFalse();
        assertThat(holds("mentoringfeed")).isFalse();
    }

    @Test
    void shouldListNoClassOfThePrivacyAdapters() {
        assertThat(ARRIVED)
                .noneMatch(arrived ->
                        arrived.equals(MentoringModules.PRIVACY) || arrived.startsWith(MentoringModules.PRIVACY + "."));
    }

    @Test
    void shouldLeaveOutOnlyThePackageOfThePrivacyAdapters() {
        assertThat(holds("mentoring.privacy.adapter")).isFalse();
        assertThat(holds("mentoring.privacy.adapter.Store")).isFalse();
        assertThat(holds("mentoring.privacy.adapter.Store$Row")).isFalse();
        assertThat(holds("mentoring.privacy.adapterfeed")).isTrue();
        assertThat(holds("mentoring.conversations.adapter.CopiedIdentityMatch")).isTrue();
    }

    @Test
    void shouldListOnlyPackagesAndClassesThatExist() {
        assertThat(MentoringModules.withoutCode(ARRIVED, names(JavaClass::getName)))
                .isEmpty();
        assertThat(MentoringModules.withoutCode(MentoringModules.INTEGRATIONS, names(JavaClass::getName)))
                .isEmpty();
        assertThat(MentoringModules.withoutCode(
                        Set.of("mentoring.integrations.slack", "mentoring.gone", "mentoring.conversations.review.Gone"),
                        names(JavaClass::getName)))
                .containsExactly("mentoring.gone", "mentoring.conversations.review.Gone");
    }

    private static boolean holds(String name) {
        return MentoringModules.holds(BASE_PACKAGE + "." + name);
    }

    private static Set<String> names(Function<JavaClass, String> name) {
        return classes.stream()
                .map(name)
                .filter(found ->
                        found.equals(BASE_PACKAGE + ".mentoring") || found.startsWith(BASE_PACKAGE + ".mentoring."))
                .collect(Collectors.toSet());
    }
}
