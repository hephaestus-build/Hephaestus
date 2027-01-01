package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common;

import org.jspecify.annotations.Nullable;

/**
 * Shared utilities for extracting typed values from GitLab GraphQL/webhook
 * response maps where values may arrive as String, Number, or null.
 */
public final class GitLabFieldUtils {

    private GitLabFieldUtils() {}

    @Nullable
    public static String asString(@Nullable Object value) {
        return value != null ? value.toString() : null;
    }
}
