package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import java.util.List;
import org.jspecify.annotations.Nullable;

/** One piece of news of an item as a session reads it. */
public record News(
        long n,
        String id,
        String what,
        List<String> touches,
        Stops stops,
        @Nullable String by) {}
