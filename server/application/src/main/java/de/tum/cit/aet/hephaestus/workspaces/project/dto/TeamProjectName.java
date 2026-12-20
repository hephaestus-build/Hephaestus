package de.tum.cit.aet.hephaestus.workspaces.project.dto;

import de.tum.cit.aet.hephaestus.platform.web.ReadableName;
import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import jakarta.validation.ReportAsSingleViolation;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.jspecify.annotations.Nullable;

/** A team project's name: a {@link ReadableName} of 1 to 100 characters, counted as code points like the column. */
@Documented
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = TeamProjectName.Validator.class)
@ReadableName
@ReportAsSingleViolation
public @interface TeamProjectName {

    int MAX_CHARACTERS = 100;

    String message() default
            "Enter a name of up to 100 characters with a visible character, without line breaks, control characters"
                    + " or hidden formatting.";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    class Validator implements ConstraintValidator<TeamProjectName, String> {

        @Override
        public boolean isValid(@Nullable String name, ConstraintValidatorContext context) {
            return name == null || name.codePointCount(0, name.length()) <= MAX_CHARACTERS; // @NotNull reports null
        }
    }
}
