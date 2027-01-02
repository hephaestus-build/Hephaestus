package de.tum.cit.aet.hephaestus.organizations.workspaces.validation;

import static java.lang.annotation.ElementType.FIELD;
import static java.lang.annotation.ElementType.PARAMETER;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;
import org.springframework.modulith.NamedInterface;

/**
 * Ensures workspace slugs follow the same constraints as creation (lowercase alphanumerics + hyphen).
 */
@NamedInterface(name = "validation", propagate = false)
@Documented
@Constraint(validatedBy = WorkspaceSlugValidator.class)
@Target({FIELD, PARAMETER})
@Retention(RUNTIME)
public @interface WorkspaceSlug {
    String message() default "Choose a non-reserved lowercase DNS label with 3 to 51 characters.";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
