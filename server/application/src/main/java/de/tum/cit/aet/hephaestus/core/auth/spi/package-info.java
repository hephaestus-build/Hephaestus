/**
 * Ports for account data that does not belong to Accounts.
 *
 * <ul>
 *   <li>Each module that holds an account's data implements {@code AccountErasureContributor}.
 *   <li>A module records an administrative decision through the {@code *Audit} port of that decision. Core implements
 *       these ports.
 * </ul>
 *
 * <p>The ports of Accounts itself are in {@code accounts.core.auth.spi}.
 */
@org.springframework.modulith.NamedInterface("auth-spi")
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.core.auth.spi;
