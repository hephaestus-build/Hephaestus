/**
 * Activity: the activity ledger ({@code activity_event}) and, in {@code activity.overview}, the read model built
 * on it. The ledger records the SCM events that {@code ActivityEventListener} handles; ADR 0024 describes which reads
 * honour a drift tombstone.
 */
@org.springframework.modulith.NamedInterface("activity")
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.work.activity;
