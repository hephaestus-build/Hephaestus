/**
 * Relationship module: a person's relationship with Hephaestus, its settings, the change feed of the person's clients
 * and the settings of each workspace. It is the lower of the two mentoring modules: {@code personal} may depend on it,
 * and {@code agent}, {@code notification} and the provider adapters sit above both. No module below it, such as
 * {@code practices} or {@code conversation}, may depend on it.
 */
@NamedInterface("relationship")
@NullMarked
package de.tum.cit.aet.hephaestus.mentoring.sessions.relationship;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;
