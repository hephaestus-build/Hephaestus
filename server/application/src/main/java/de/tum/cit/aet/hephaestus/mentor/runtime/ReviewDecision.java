package de.tum.cit.aet.hephaestus.mentor.runtime;

import org.jspecify.annotations.Nullable;

/** What the team call wrote for the team's guidance and the discussion. */
public record ReviewDecision(@Nullable ReviewOutcome advice, ReviewOutcome post) {}
