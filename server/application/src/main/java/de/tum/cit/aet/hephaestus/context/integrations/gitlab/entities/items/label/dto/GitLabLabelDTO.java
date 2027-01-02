package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.label.dto;

import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabFieldUtils;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabSyncConstants;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * A label from a list of a project's labels.
 *
 * @param nativeId GitLab's number of the label, unique on the whole server
 * @param ofGroup whether a group above the project holds the label
 */
public record GitLabLabelDTO(
        long nativeId,
        boolean ofGroup,
        String title,
        @Nullable String color,
        @Nullable String description,
        @Nullable String createdAt,
        @Nullable String updatedAt) {

    /** @return null if the node names no label */
    public static @Nullable GitLabLabelDTO fromGraphQlNode(@Nullable Map<String, Object> node) {
        if (node == null
                || !(node.get("id") instanceof String globalId)
                || !(node.get("title") instanceof String title)
                || title.isBlank()) return null;
        long nativeId;
        try {
            nativeId = GitLabSyncConstants.extractNumericId(globalId);
        } catch (IllegalArgumentException notAnId) {
            return null;
        }
        return new GitLabLabelDTO(
                nativeId,
                globalId.contains("/GroupLabel/"),
                title,
                (String) node.get("color"),
                (String) node.get("description"),
                GitLabFieldUtils.asString(node.get("createdAt")),
                GitLabFieldUtils.asString(node.get("updatedAt")));
    }
}
