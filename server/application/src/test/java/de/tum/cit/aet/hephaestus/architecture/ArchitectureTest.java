package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.stereotype.Repository;
import org.springframework.web.bind.annotation.RestController;

/**
 * Core Architecture Tests - Critical architectural invariants.
 *
 * <p>These tests enforce fundamental architectural constraints that prevent
 * architectural erosion and maintain system integrity:
 *
 * <h2>Test Categories (Priority Order)</h2>
 * <ol>
 *   <li><b>Structural Integrity</b> - Cycle detection, layering violations</li>
 *   <li><b>Module Boundaries</b> - Bounded context isolation, SPI patterns</li>
 *   <li><b>Spring Patterns</b> - Framework best practices</li>
 *   <li><b>Coding Standards</b> - General code quality</li>
 * </ol>
 *
 * <p>All thresholds are defined in {@link ArchitectureTestConstants}.
 *
 * @see ArchitectureTestConstants
 * @see <a href="https://www.archunit.org/userguide/html/000_Index.html">ArchUnit User Guide</a>
 */
class ArchitectureTest extends HephaestusArchitectureTest {

    // STRUCTURAL INTEGRITY - Critical architectural invariants

    @Nested
    class StructuralIntegrity {

        /**
         * Controllers should only delegate to services.
         *
         * <p>Controllers are thin entry points - they should not contain
         * business logic or access data layer directly.
         */
        @Test
        void controllersDoNotAccessRepositories() {
            ArchRule rule = noClasses()
                    .that()
                    .areMetaAnnotatedWith(RestController.class)
                    .should()
                    .dependOnClassesThat(DescribedPredicate.describe(
                            "Spring repositories",
                            type -> type.isMetaAnnotatedWith(Repository.class)
                                    || type.isAssignableTo(org.springframework.data.repository.Repository.class)))
                    .because("Controllers should delegate to services, not access data layer directly");
            rule.check(classes);
        }
    }
}
