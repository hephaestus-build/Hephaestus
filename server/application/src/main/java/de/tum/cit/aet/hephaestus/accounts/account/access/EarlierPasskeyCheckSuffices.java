package de.tum.cit.aet.hephaestus.accounts.account.access;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks an instance-admin mutation that accepts a passkey check as old as a read does, instead of a check from the last
 * minutes. An account that needs a passkey and has no check in that window is still refused.
 *
 * <p>Only for a change that protects people and must not wait. {@code AdminPasskeyScopeArchitectureTest} lists the
 * handlers that carry it.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface EarlierPasskeyCheckSuffices {
    /** Why this mutation must not wait for a new passkey check. */
    String reason();
}
