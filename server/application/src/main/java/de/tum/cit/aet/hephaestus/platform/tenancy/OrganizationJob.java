package de.tum.cit.aet.hephaestus.platform.tenancy;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** A scheduled pass or a callback that must run in an organization. */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface OrganizationJob {
    Scope value() default Scope.ACTIVE;

    enum Scope {
        ACTIVE,
        INCLUDING_SUSPENDED,
        FIRST,
        CURRENT
    }
}
