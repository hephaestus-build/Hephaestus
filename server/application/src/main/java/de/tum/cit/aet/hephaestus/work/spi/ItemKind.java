package de.tum.cit.aet.hephaestus.work.spi;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Locale;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

public record ItemKind(String value) {
    public static final int MAX_LENGTH = 64;

    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public ItemKind {
        Objects.requireNonNull(value);
        if (value.length() > MAX_LENGTH || !value.matches("[a-z][a-z0-9_]*[.][a-z][a-z0-9_]*"))
            throw new IllegalArgumentException("Invalid item kind");
    }

    @JsonValue
    @Override
    public String value() {
        return value;
    }

    public static final String GITHUB_REPOSITORY = "github.repository";
    public static final String GITHUB_ISSUE = "github.issue";
    public static final String GITHUB_PULL_REQUEST = "github.pull_request";
    public static final String GITHUB_PULL_REQUEST_REVIEW = "github.pull_request_review";
    public static final String GITHUB_DISCUSSION = "github.discussion";
    public static final String GITHUB_PROJECT = "github.project";
    public static final String GITLAB_PROJECT = "gitlab.project";
    public static final String GITLAB_WORK_ITEM = "gitlab.work_item";
    public static final String GITLAB_MERGE_REQUEST = "gitlab.merge_request";

    public @Nullable String sourceTool() {
        return switch (value) {
            case DOCUMENT -> "OUTLINE";
            case "chat.thread" -> "SLACK";
            case CAPTURED_BOARD -> null;
            default -> value.substring(0, value.indexOf('.')).toUpperCase(Locale.ROOT);
        };
    }

    /** The selector shared by practices. Evidence always names the native kind. */
    public String common() {
        return switch (value) {
            case GITHUB_PULL_REQUEST, GITLAB_MERGE_REQUEST -> "change";
            case GITHUB_ISSUE, GITLAB_WORK_ITEM -> "issue";
            case GITHUB_PULL_REQUEST_REVIEW -> "review";
            case DOCUMENT -> "document";
            case "chat.thread" -> "conversation";
            case CAPTURED_BOARD, "figma.file" -> "design";
            default -> value;
        };
    }

    public boolean isRepositoryWork() {
        return switch (value) {
            case GITHUB_REPOSITORY,
                    GITHUB_ISSUE,
                    GITHUB_PULL_REQUEST,
                    GITHUB_PULL_REQUEST_REVIEW,
                    GITHUB_DISCUSSION,
                    GITLAB_PROJECT,
                    GITLAB_WORK_ITEM,
                    GITLAB_MERGE_REQUEST -> true;
            default -> false;
        };
    }

    public boolean isRepository() {
        return value.equals(GITHUB_REPOSITORY) || value.equals(GITLAB_PROJECT);
    }

    public boolean isIssue() {
        return value.equals(GITHUB_ISSUE) || value.equals(GITLAB_WORK_ITEM);
    }

    public boolean isChange() {
        return value.equals(GITHUB_PULL_REQUEST) || value.equals(GITLAB_MERGE_REQUEST);
    }

    public static final String DOCUMENT = "docs.document";

    public boolean isDocument() {
        return value.equals(DOCUMENT);
    }

    /** A board that a member sent for a review. */
    public static final String CAPTURED_BOARD = "design.board";

    /**
     * Whether a review reads the kind only as a version that a person sent to Hephaestus and that never changes. No
     * person and no team owns such work: everybody who opened it reads its reviews.
     */
    public boolean isCapturedWork() {
        return value.equals(CAPTURED_BOARD);
    }
}
