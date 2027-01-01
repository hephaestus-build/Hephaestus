package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.type;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.modulith.NamedInterface;

/**
 * Architecture tests for the handler module.
 *
 * <p>Enforces module boundaries:
 * <ul>
 *   <li>SPI package has no Spring or source-control dependencies
 *   <li>Handler implementations do not reach into sandbox internals
 * </ul>
 *
 * <p>Analogous to {@link SandboxArchitectureTest} for sandbox SPI isolation.
 */
class HandlerArchitectureTest extends HephaestusArchitectureTest {

    @Nested
    class SpiIsolation {

        @Test
        void spiShouldNotDependOnSpring() {
            noClasses()
                    .that()
                    .resideInAPackage("..reviews.triggers.handler.spi..")
                    .should()
                    .dependOnClassesThat(resideInAPackage("org.springframework..")
                            // The annotation of a module's interface is the only way to publish a type to another
                            // module.
                            .and(not(type(NamedInterface.class))))
                    .because("SPI types must be framework-agnostic — no Spring annotations or imports")
                    .check(classes);
        }

        @Test
        void spiShouldNotDependOnHandlerImpl() {
            noClasses()
                    .that()
                    .resideInAPackage("..reviews.triggers.handler.spi..")
                    .should()
                    .dependOnClassesThat()
                    .resideInAnyPackage("..reviews.triggers.handler", "..mentoring.handler")
                    .because("SPI must not reference implementation details")
                    .check(classes);
        }
    }

    @Nested
    class HandlerImplIsolation {

        @Test
        void handlersShouldNotDependOnKubernetesInternals() {
            noClasses()
                    .that()
                    .resideInAnyPackage("..reviews.triggers.handler..", "..mentoring.handler..")
                    .should()
                    .dependOnClassesThat()
                    .resideInAPackage("io.fabric8..")
                    .because("Handlers prepare context but never interact with Kubernetes directly")
                    .check(classes);
        }

        @Test
        void handlersShouldNotDependOnPracticeAgent() {
            noClasses()
                    .that()
                    .resideInAnyPackage("..reviews.triggers.handler..", "..mentoring.handler..")
                    .should()
                    .dependOnClassesThat()
                    .resideInAPackage("..ai.practice..")
                    .because("Handlers and the practice agent are independent modules — the executor bridges them")
                    .check(classes);
        }
    }
}
