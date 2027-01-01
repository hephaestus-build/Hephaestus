package de.tum.cit.aet.hephaestus.learning.material.dto;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT, ElementType.TYPE_USE})
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = {})
@NotBlank
@Size(min = 3, max = 64)
@Pattern(regexp = "^[a-z0-9]+(-[a-z0-9]+)*$")
public @interface ValidLearningKey {
    String message() default "Use 3 to 64 lowercase letters and digits, with single hyphens between them.";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
