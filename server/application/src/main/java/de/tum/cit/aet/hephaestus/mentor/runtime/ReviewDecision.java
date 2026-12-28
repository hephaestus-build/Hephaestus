package de.tum.cit.aet.hephaestus.mentor.runtime;

import org.jspecify.annotations.Nullable;

/** What the board call wrote for the discussion. A board has no guidance, so {@code advice} says that none ran. */
public record ReviewDecision(@Nullable ReviewOutcome advice, ReviewOutcome post) {}
