package de.tum.cit.aet.hephaestus.practices.contract;

import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** The explanation and delivery requirements of the exact version that a result names. */
public record FeedbackContext(
        @Nullable String name,
        @Nullable String reason,
        @Nullable String example,
        List<String> limits,
        boolean commentAtPlace,
        long meaningKey,
        @Nullable Map<String, List<String>> requiredState) {}
