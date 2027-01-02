package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common;

import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.dto.GitLabWebhookLabel;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** A label as an issue or a merge request names it. */
public record SyncLabelData(
        @Nullable Long nativeId,
        @Nullable String title,
        @Nullable String color) {
    public static SyncLabelData from(Map<String, Object> label) {
        return new SyncLabelData(
                label.get("id") instanceof String globalId ? numericId(globalId) : null,
                (String) label.get("title"),
                (String) label.get("color"));
    }

    public static SyncLabelData from(GitLabWebhookLabel label) {
        return new SyncLabelData(label.id(), label.title(), label.color());
    }

    private static @Nullable Long numericId(String globalId) {
        try {
            return GitLabSyncConstants.extractNumericId(globalId);
        } catch (IllegalArgumentException notAnId) {
            return null;
        }
    }
}
