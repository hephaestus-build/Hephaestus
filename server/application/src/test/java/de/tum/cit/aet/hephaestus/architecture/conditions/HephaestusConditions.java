package de.tum.cit.aet.hephaestus.architecture.conditions;

import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import jakarta.validation.constraints.NotNull;

/**
 * Reusable ArchUnit conditions for Hephaestus architecture tests.
 *
 * <p>These conditions encapsulate common patterns to avoid code duplication
 * across architecture test files. All conditions are designed to be composable
 * and provide clear, actionable violation messages.
 *
 * <h2>Usage</h2>
 * <pre>{@code
 * import static de.tum.cit.aet.hephaestus.architecture.conditions.HephaestusConditions.*;
 *
 * ArchRule rule = classes()
 *     .that().areAnnotatedWith(Service.class)
 *     .should(haveWorkspaceAwareDependencies(names))
 *     .because("A job names the workspace that it works in");
 * }</pre>
 *
 * @see com.tngtech.archunit.lang.ArchCondition
 */
public final class HephaestusConditions {

    private HephaestusConditions() {
        // Utility class - prevent instantiation
    }

    /**
     * Condition that checks explicit authorization for HTTP endpoints.
     *
     * <p>Only checks methods that have HTTP mapping annotations (@GetMapping, etc.).
     *
     * @return condition that validates security on endpoints
     */
    public static ArchCondition<JavaMethod> haveExplicitSecurityIfEndpoint() {
        return new ArchCondition<>("have explicit security if HTTP endpoint") {
            @Override
            public void check(JavaMethod method, ConditionEvents events) {
                if (!isHttpEndpoint(method)) {
                    return;
                }

                boolean hasSecurityAnnotation = method.isAnnotatedWith(
                                "org.springframework.security.access.prepost.PreAuthorize")
                        || method.getOwner().isAnnotatedWith("org.springframework.security.access.prepost.PreAuthorize")
                        || method.getAnnotations().stream()
                                .anyMatch(a -> a.getRawType().getName().contains("Require")
                                        || a.getRawType().getName().contains("Ensure"))
                        || method.getOwner().getAnnotations().stream()
                                .anyMatch(a -> a.getRawType().getName().contains("Require")
                                        || a.getRawType().getName().contains("Ensure"));

                if (!hasSecurityAnnotation) {
                    events.add(SimpleConditionEvent.violated(
                            method,
                            String.format(
                                    "%s.%s is an endpoint without explicit security",
                                    method.getOwner().getSimpleName(), method.getName())));
                }
            }
        };
    }

    /**
     * Condition that validates Workspace fields have non-null constraints.
     *
     * @return condition that validates workspace field nullability
     */
    public static ArchCondition<JavaField> beNotNullableIfWorkspaceType() {
        return new ArchCondition<>("be not nullable if Workspace type") {
            @Override
            public void check(JavaField field, ConditionEvents events) {
                if (!field.getRawType().getSimpleName().equals("Workspace")) {
                    return;
                }

                boolean hasNotNullAnnotation = field.isAnnotatedWith(NotNull.class)
                        || field.isAnnotatedWith("org.jetbrains.annotations.NotNull");

                boolean hasNonNullableJoinColumn = field.getAnnotations().stream()
                        .filter(a -> a.getRawType().getSimpleName().equals("JoinColumn"))
                        .findFirst()
                        .map(a -> {
                            try {
                                Object nullable = a.getExplicitlyDeclaredProperty("nullable");
                                return Boolean.FALSE.equals(nullable);
                            } catch (Exception e) {
                                return false;
                            }
                        })
                        .orElse(false);

                boolean hasRequiredManyToOne = field.getAnnotations().stream()
                        .filter(a -> a.getRawType().getSimpleName().equals("ManyToOne"))
                        .findFirst()
                        .map(a -> {
                            try {
                                Object optional = a.getExplicitlyDeclaredProperty("optional");
                                return Boolean.FALSE.equals(optional);
                            } catch (Exception e) {
                                return false;
                            }
                        })
                        .orElse(false);

                if (!hasNotNullAnnotation && !hasNonNullableJoinColumn && !hasRequiredManyToOne) {
                    events.add(SimpleConditionEvent.violated(
                            field,
                            String.format(
                                    "NULLABLE WORKSPACE: %s.%s should have @NotNull or @JoinColumn(nullable=false)",
                                    field.getOwner().getSimpleName(), field.getName())));
                }
            }
        };
    }

    // HELPER METHODS - Predicates

    /**
     * Checks if a method is an HTTP endpoint (has @GetMapping, @PostMapping, etc.).
     *
     * @param method the method to check
     * @return true if the method has an HTTP mapping annotation
     */
    public static boolean isHttpEndpoint(JavaMethod method) {
        return (method.isAnnotatedWith("org.springframework.web.bind.annotation.GetMapping")
                || method.isAnnotatedWith("org.springframework.web.bind.annotation.PostMapping")
                || method.isAnnotatedWith("org.springframework.web.bind.annotation.PutMapping")
                || method.isAnnotatedWith("org.springframework.web.bind.annotation.DeleteMapping")
                || method.isAnnotatedWith("org.springframework.web.bind.annotation.PatchMapping")
                || method.isAnnotatedWith("org.springframework.web.bind.annotation.RequestMapping"));
    }
}
