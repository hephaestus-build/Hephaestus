package de.tum.cit.aet.hephaestus.architecture;

import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaModifier;
import de.tum.cit.aet.hephaestus.testconfig.OwnApplication;
import de.tum.cit.aet.hephaestus.testconfig.OwnDoubles;
import de.tum.cit.aet.hephaestus.testconfig.OwnMock;
import de.tum.cit.aet.hephaestus.testconfig.OwnSpy;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.platform.commons.support.AnnotationSupport;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.BootstrapUtils;
import org.springframework.test.context.MergedContextConfiguration;
import org.springframework.test.context.TestContextAnnotationUtils;

/**
 * The integration tests start the server as seldom as they can: one start takes longer than hundreds of tests, and most
 * tests wait for it. Spring starts the server once for each different configuration of the test classes. This test
 * compares those configurations and starts nothing.
 */
class TestApplicationsTest extends HephaestusArchitectureTest {

    /** One class for each application, by its name below the root package. */
    private static final List<String> APPLICATIONS = List.of(
            "testconfig.BaseIntegrationTest", // Almost every class: all parts of the server, with fake providers.
            "reviews.review.ReviewEndToEndIntegrationTest"); // The parts that run agents.

    private static final String INSTEAD =
            "Use an application that exists: tell its fake providers what to answer, or replace a bean for one test"
                    + " with @OwnMock or @OwnSpy";

    @Test
    void shouldStartTheServerForNoOtherConfigurationThanTheNamedOnes() {
        Map<MergedContextConfiguration, List<String>> classesOfEach = classesWithTests.stream()
                .filter(type -> !type.getModifiers().contains(JavaModifier.ABSTRACT))
                .map(JavaClass::reflect)
                .filter(TestApplicationsTest::usesTheServerInTheSuite)
                .collect(Collectors.groupingBy(
                        TestApplicationsTest::application,
                        Collectors.mapping(Class::getSimpleName, Collectors.toList())));

        for (String name : APPLICATIONS) {
            Class<?> type = classesWithTests.get(BASE_PACKAGE + "." + name).reflect();
            assertThat(classesOfEach.remove(application(type)))
                    .as("classes with the application of %s", name)
                    .isNotNull();
        }
        assertThat(classesOfEach.values())
                .as("classes with an application of their own. %s", INSTEAD)
                .isEmpty();
    }

    /** Each of these proves something about the start itself. */
    @Test
    void shouldStartAnotherServerOnlyForAProofAboutAStart() {
        assertThat(classesWithTests.get(OwnApplication.class).getMethodCallsToSelf().stream()
                        .map(call -> call.getOriginOwner().getSimpleName())
                        .distinct())
                .as(INSTEAD)
                .containsExactlyInAnyOrder(
                        "ConnectionsStartsAloneIntegrationTest",
                        "EvaluationIntegrationTest",
                        "PersonDataRecoveryStartupIntegrationTest",
                        "ScrapeContractIntegrationTest");
    }

    /** Without this check, each test of such a class fails only when the whole suite runs. */
    @Test
    void shouldNameEachBeanThatATestReplaces() {
        assertThat(classesWithTests.stream()
                        .flatMap(type -> type.getFields().stream())
                        .filter(field -> field.isAnnotatedWith(OwnMock.class) || field.isAnnotatedWith(OwnSpy.class))
                        // No proxy can stand before the clock, so OwnDoubles wraps it by hand.
                        .filter(field -> !field.getRawType().isEquivalentTo(Clock.class))
                        .filter(field -> !OwnDoubles.canStandForABeanOf(
                                field.getRawType().reflect())))
                .as("fields whose type OwnDoubles does not name")
                .isEmpty();
    }

    private static boolean usesTheServerInTheSuite(Class<?> type) {
        List<String> tags = AnnotationSupport.findRepeatableAnnotations(type, Tag.class).stream()
                .map(Tag::value)
                .toList();
        return tags.contains("integration")
                && !tags.contains("live")
                && !type.isAnnotationPresent(EnabledIfEnvironmentVariable.class)
                && TestContextAnnotationUtils.hasAnnotation(type, SpringBootTest.class);
    }

    private static MergedContextConfiguration application(Class<?> type) {
        return BootstrapUtils.resolveTestContextBootstrapper(type).buildMergedContextConfiguration();
    }
}
