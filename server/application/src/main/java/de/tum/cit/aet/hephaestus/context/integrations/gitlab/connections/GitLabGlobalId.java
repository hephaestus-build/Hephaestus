package de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections;

import java.util.regex.Pattern;

final class GitLabGlobalId {
    private GitLabGlobalId() {}

    private static final Pattern PATTERN = Pattern.compile("^gid://gitlab/[A-Za-z:]+/(\\d+)$");

    static long extractNumericId(String globalId) {
        if (globalId == null || globalId.isBlank()) {
            throw new IllegalArgumentException("GitLab Global ID must not be null or blank");
        }

        var matcher = PATTERN.matcher(globalId);
        if (!matcher.matches()) {
            throw new IllegalArgumentException(
                    "Invalid GitLab Global ID format: '" + globalId + "'. Expected: gid://gitlab/<Type>/<numericId>");
        }

        return Long.parseLong(matcher.group(1));
    }
}
