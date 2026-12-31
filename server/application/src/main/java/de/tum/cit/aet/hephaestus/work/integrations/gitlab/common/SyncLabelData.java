package de.tum.cit.aet.hephaestus.work.integrations.gitlab.common;

import java.util.Map;
import org.jspecify.annotations.Nullable;

/** A label as an issue or a merge request names it in a GraphQL answer. */
public record SyncLabelData(
        @Nullable String globalId,
        @Nullable String title,
        @Nullable String color) {
    public static SyncLabelData from(Map<String, Object> label) {
        return new SyncLabelData((String) label.get("id"), (String) label.get("title"), (String) label.get("color"));
    }
}
