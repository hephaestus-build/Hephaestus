package de.tum.cit.aet.hephaestus.mentor.memory;

import java.util.UUID;

/** The person's goal as one private answer to them uses it: its id, and their own words as they are now. */
public record GoalForAnswer(UUID id, String words) {}
