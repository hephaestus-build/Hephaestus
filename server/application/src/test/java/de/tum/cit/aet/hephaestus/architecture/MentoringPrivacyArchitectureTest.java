package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import java.util.function.Predicate;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Mentoring and Plans each keep their privacy adapters closed (ADR 0188). Each package holds only
 * adapters that implement the privacy SPI of Platform, their direct
 * helpers, classes that read the stores through {@link OwnedStores}, and their nested classes. No other class
 * calls into it. The SPI reaches the adapters, and other Mentor code follows the rules in full.
 */
class MentoringPrivacyArchitectureTest extends HephaestusArchitectureTest {
    static final DescribedPredicate<JavaClass> PLAN_ADAPTERS = resideInAPackage(BASE_PACKAGE + ".plans.privacy..");
    private static final String SPI = BASE_PACKAGE + ".platform.privacy.spi";

    @Test
    void shouldKeepThePrivacyAdaptersClosed() {
        closed(PLAN_ADAPTERS).check(classes);
        closed(MentoringModules.PERSON_DATA_ADAPTER).check(classes);
    }

    @Test
    void shouldHoldOnlyAdaptersOfThePrivacySpi() {
        adaptersOnly(PLAN_ADAPTERS, HephaestusArchitectureTest::inProduction).check(classes);
        adaptersOnly(MentoringModules.PERSON_DATA_ADAPTER, HephaestusArchitectureTest::inProduction)
                .check(classes);
    }

    @Test
    void shouldRefuseACallerFromOutsideAndAClassWithoutTheRole() {
        var fixture = new ClassFileImporter()
                .importClasses(Store.class, Store.Row.class, Helper.class, Reader.class, Stray.class, Caller.class);
        DescribedPredicate<JavaClass> inside = DescribedPredicate.describe(
                "a fixture adapter",
                type -> Stream.of(Store.class, Store.Row.class, Helper.class, Reader.class, Stray.class)
                        .anyMatch(type::isEquivalentTo));

        assertThat(closed(inside).evaluate(fixture).getFailureReport().getDetails())
                .isNotEmpty()
                .allSatisfy(detail -> assertThat(detail).contains(Caller.class.getName(), Helper.class.getName()));
        assertThat(adaptersOnly(inside, type -> true)
                        .evaluate(fixture)
                        .getFailureReport()
                        .getDetails())
                .singleElement()
                .asString()
                .contains(Stray.class.getName());
    }

    static ArchRule closed(DescribedPredicate<JavaClass> inside) {
        return noClasses()
                .that(not(inside))
                .should()
                .dependOnClassesThat(inside)
                .because("only the privacy SPI reaches the Mentor's person-data adapters");
    }

    /**
     * A test that implements the SPI inside the package must not admit a stray production class, so only the users that
     * {@code counted} accepts make a class a helper.
     */
    static ArchRule adaptersOnly(DescribedPredicate<JavaClass> inside, Predicate<JavaClass> counted) {
        return classes()
                .that(inside)
                .should(new ArchCondition<>("implement the privacy SPI, read owned stores or help an SPI adapter") {
                    @Override
                    public void check(JavaClass type, ConditionEvents events) {
                        if (type.getSimpleName().equals("package-info")) return;
                        JavaClass top = outermost(type, inside);
                        boolean adapter = implementsSpi(top)
                                || top.getMethodCallsFromSelf().stream()
                                        .anyMatch(call -> call.getTargetOwner().isEquivalentTo(OwnedStores.class)
                                                && call.getName().equals("stores"))
                                || top.getDirectDependenciesToSelf().stream()
                                        .map(dependency -> dependency.getOriginClass())
                                        .filter(counted)
                                        .map(origin -> outermost(origin, inside))
                                        .anyMatch(origin ->
                                                !origin.equals(top) && inside.test(origin) && implementsSpi(origin));
                        events.add(new SimpleConditionEvent(
                                type,
                                adapter,
                                type.getName() + " implements no type of " + SPI
                                        + " and neither reads owned stores nor helps an adapter"));
                    }
                })
                .because("only the privacy adapters use the JDBC stores of the privacy SPI");
    }

    /** The class that declares {@code type} at the top of {@code inside}, so a nested class counts as its owner. */
    private static JavaClass outermost(JavaClass type, DescribedPredicate<JavaClass> inside) {
        JavaClass top = type;
        while (top.getEnclosingClass().filter(inside).isPresent())
            top = top.getEnclosingClass().orElseThrow();
        return top;
    }

    private static boolean implementsSpi(JavaClass type) {
        return Stream.concat(type.getAllRawInterfaces().stream(), type.getAllRawSuperclasses().stream())
                .anyMatch(parent -> parent.getPackageName().equals(SPI));
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private abstract static class Store implements PersonDataContributor {
        private final Helper helper = new Helper();

        private record Row(long id) {}
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class Helper {}

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class Reader {
        int count(OwnedStores stores) {
            return stores.stores().size();
        }
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class Stray {}

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class Caller {
        private final Helper helper = new Helper();
    }
}
