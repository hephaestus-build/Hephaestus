package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Hephaestus no longer keeps something that these items showed, and no session repeats it any more. A comment on shared
 * work that can rest on it must go too.
 *
 * @param items for each item, since when it showed that
 * @param to the end of the looks that could still show it
 */
public record WorkForgotten(UUID id, long workspaceId, Map<Long, Instant> items, Instant to) {}
