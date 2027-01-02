package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noConstructors;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static de.tum.cit.aet.hephaestus.architecture.conditions.HephaestusConditions.haveExplicitSecurityIfEndpoint;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.reactive.function.client.WebClient;

/**
 * Spring & DDD Architecture Tests.
 *
 * <p>These tests enforce Spring best practices and DDD patterns:
 * <ul>
 *   <li>Layered architecture enforcement</li>
 *   <li>DTO boundary protection</li>
 *   <li>Security annotation coverage</li>
 *   <li>Service layer isolation</li>
 *   <li>DDD aggregate patterns</li>
 *   <li>Package structure conventions</li>
 * </ul>
 *
 * <p>All thresholds are defined in {@link ArchitectureTestConstants}.
 *
 * @see ArchitectureTestConstants
 * @see ArchitectureTest for core architecture tests
 */
@DisplayName("Spring & DDD Architecture")
class AdvancedArchitectureTest extends HephaestusArchitectureTest {

    // LAYERED ARCHITECTURE - Strict dependency direction

    /** A GitLab client that takes a plain builder resolves through system DNS, which no egress check sees. */
    @Test
    void gitLabClientsConnectThroughTheCheckedBuilder() {
        ArchRule rule = noConstructors()
                .that()
                .areDeclaredInClassesThat()
                .resideInAPackage(BASE_PACKAGE + "..gitlab..")
                .should()
                .haveRawParameterTypes(DescribedPredicate.describe(
                        "a WebClient.Builder parameter",
                        (List<JavaClass> types) ->
                                types.stream().anyMatch(type -> type.isAssignableTo(WebClient.Builder.class))))
                .because("every GitLab API client takes GitLabWebClients");
        rule.check(classes);
    }

    // SECURITY - Ensure all endpoints are protected

    @Nested
    class SecurityTests {

        @Test
        void shouldNameOnlyExistingClassesInTheAnonymousEndpointAllowlist() {
            AllowlistEntries.assertEachNamesAClass(
                    "AnonymousEndpointAllowlist.HANDLERS", AnonymousEndpointAllowlist.HANDLERS, classes);
        }

        @Test
        void controllerMethodsHaveExplicitSecurity() {
            ArchRule rule = methods()
                    .that()
                    .areDeclaredInClassesThat()
                    .areAnnotatedWith(RestController.class)
                    .and()
                    .arePublic()
                    .should(haveExplicitSecurityIfEndpoint())
                    .because("All endpoints must have explicit security");

            rule.check(classes);
        }
    }

    // CONTROLLER PATTERNS - Thin controllers

    @Nested
    @DisplayName("Controller Patterns")
    class ControllerPatternTests {

        @Test
        void controllersDoNotAccessJpaDirectly() {
            ArchRule rule = noClasses()
                    .that()
                    .areMetaAnnotatedWith(RestController.class)
                    .should()
                    .dependOnClassesThat()
                    .areAssignableTo(EntityManager.class)
                    .because("Controllers should not access JPA directly - use services");
            rule.check(classes);
        }

        /** Shared source-control code, and the code of GitHub and GitLab in each module. */
        private static final Pattern SOURCE_CONTROL_TYPE =
                Pattern.compile("\\.(?:scm|integrations\\.git(?:hub|lab))\\.");

        @Test
        void controllersDoNotReturnEntities() {
            ArchCondition<JavaMethod> notReturnEntity = new ArchCondition<>("not return JPA entity") {
                @Override
                public void check(JavaMethod method, ConditionEvents events) {
                    boolean hasMapping = method.isAnnotatedWith(GetMapping.class)
                            || method.isAnnotatedWith(PostMapping.class)
                            || method.isAnnotatedWith(PutMapping.class)
                            || method.isAnnotatedWith(DeleteMapping.class)
                            || method.isAnnotatedWith(PatchMapping.class);

                    if (!hasMapping) {
                        return;
                    }

                    String returnType = method.getRawReturnType().getName();
                    if (SOURCE_CONTROL_TYPE.matcher(returnType).find()
                            && !returnType.endsWith("DTO")
                            && !returnType.contains("ResponseEntity")
                            && !returnType.contains("Void")
                            && !returnType.equals("void")) {
                        events.add(SimpleConditionEvent.violated(
                                method,
                                String.format(
                                        "Method %s.%s returns entity type %s - use DTO",
                                        method.getOwner().getSimpleName(), method.getName(), returnType)));
                    }
                }
            };

            ArchRule rule = methods()
                    .that()
                    .areDeclaredInClassesThat()
                    .areAnnotatedWith(RestController.class)
                    .should(notReturnEntity)
                    .because("Controllers should return DTOs, not entities");

            rule.check(classes);
        }
    }
}
