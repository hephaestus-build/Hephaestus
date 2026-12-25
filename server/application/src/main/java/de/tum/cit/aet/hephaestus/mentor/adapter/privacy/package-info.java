/**
 * The mentor's adapters of the privacy SPI of Accounts: the catalogs and stores that export and erase a person's
 * feedback, team guidance and copies, and the helpers that only they use. No other code calls into this package.
 * {@code MentorPrivacyArchitectureTest} keeps it that way, because the rules for the mentor's own code pass over this
 * package by its role, except the rules for its telemetry (ADR 0188).
 */
@NullMarked
package de.tum.cit.aet.hephaestus.mentor.adapter.privacy;

import org.jspecify.annotations.NullMarked;
