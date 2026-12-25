package de.tum.cit.aet.hephaestus.architecture;

import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.domain.JavaType;
import de.tum.cit.aet.hephaestus.testconfig.OwnApplication;
import de.tum.cit.aet.hephaestus.testconfig.OwnDoubles;
import de.tum.cit.aet.hephaestus.testconfig.OwnMock;
import de.tum.cit.aet.hephaestus.testconfig.OwnSpy;
import de.tum.cit.aet.hephaestus.testconfig.SharedTestDoubles;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.platform.commons.support.AnnotationSupport;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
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
            var named =
                    application(classesWithTests.get(BASE_PACKAGE + "." + name).reflect());
            assertThat(classesOfEach.keySet())
                    .as("the applications of the tests, with the one of %s", name)
                    .contains(named);
            classesOfEach.remove(named);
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

    /**
     * The mocks of {@link SharedTestDoubles} are beans of every test. A stub, a check or a reset of one reaches the tests
     * that run beside it. The stub-only mock is left out: it keeps no call, and every test reads the same answer.
     */
    @Test
    void shouldOwnEachMockOfEveryTestThatItInjects() {
        var shared = classesWithTests.get(SharedTestDoubles.class).getMethods().stream()
                .filter(bean -> callsMockito(bean, "mock") && !callsMockito(bean, "withSettings"))
                .map(JavaMethod::getRawReturnType)
                .toList();
        assertThat(shared).as("the mocks that every test shares").isNotEmpty();

        assertThat(classesWithTests.stream()
                        .filter(type -> !inProduction(type))
                        .flatMap(TestApplicationsTest::injected)
                        .filter(point ->
                                point.type().getAllInvolvedRawTypes().stream().anyMatch(shared::contains))
                        .map(InjectionPoint::name))
                .as("injected mocks that other tests use too: annotate the field with @OwnMock")
                .isEmpty();
    }

    private static boolean callsMockito(JavaMethod method, String name) {
        return method.getMethodCallsFromSelf().stream()
                .anyMatch(call -> call.getTargetOwner().isEquivalentTo(Mockito.class)
                        && call.getName().equals(name));
    }

    private record InjectionPoint(String name, JavaType type) {}

    /** The fields and the parameters that the application fills, without those that {@link OwnMock} replaces. */
    private static Stream<InjectionPoint> injected(JavaClass type) {
        return Stream.concat(
                type.getFields().stream()
                        .filter(field -> field.isAnnotatedWith(Autowired.class) || field.isAnnotatedWith(OwnSpy.class))
                        .map(field -> new InjectionPoint(field.getFullName(), field.getType())),
                type.getCodeUnits().stream()
                        .flatMap(unit -> unit.getParameters().stream()
                                .filter(parameter -> unit.isAnnotatedWith(Autowired.class)
                                        || parameter.isAnnotatedWith(Autowired.class))
                                .map(parameter -> new InjectionPoint(unit.getFullName(), parameter.getType()))));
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
