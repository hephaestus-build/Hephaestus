package de.tum.cit.aet.hephaestus.accounts.account.access;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Gives an operation a request budget. A request above it is answered with 429 before the operation runs.
 *
 * <p>The counterpart to {@link RateLimitExempt}: {@code RateLimitByDefaultArchTest} requires every operation that is
 * open to anyone, or that it recognizes as costly, to carry exactly one of the two.
 */
@Documented
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface RateLimited {
    RateLimit value();
}
