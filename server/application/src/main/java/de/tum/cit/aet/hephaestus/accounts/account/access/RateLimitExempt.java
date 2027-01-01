package de.tum.cit.aet.hephaestus.accounts.account.access;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Marks an open or costly operation that deliberately has no {@link RateLimited budget}, with a mandatory reason. */
@Documented
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface RateLimitExempt {
    /** Why no budget is needed (e.g. "answers a document from memory"). */
    String reason();
}
