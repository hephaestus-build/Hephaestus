package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import org.jspecify.annotations.Nullable;

/**
 * Where a problem is, or where a text stands on the work.
 *
 * @param end the last line, if it is more than one
 */
public record Where(
        String path, @Nullable Integer line, @Nullable Integer end) {}
