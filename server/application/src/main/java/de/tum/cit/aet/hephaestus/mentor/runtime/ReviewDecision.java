package de.tum.cit.aet.hephaestus.mentor.runtime;

import org.jspecify.annotations.Nullable;

/** What the team call wrote for the discussion. A team has no guidance, so {@code advice} says that none ran. */
public record ReviewDecision(@Nullable ReviewOutcome advice, ReviewOutcome post) {}
