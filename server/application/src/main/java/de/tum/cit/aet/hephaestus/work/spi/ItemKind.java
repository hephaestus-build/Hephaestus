package de.tum.cit.aet.hephaestus.work.spi;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Objects;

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

    public String common() {
        return switch (value) {
            case "scm.pull_request", "github.pull_request", "gitlab.merge_request" -> "change";
            case "scm.issue", "github.issue", "gitlab.work_item" -> "issue";
            case "scm.pull_request_review", "github.pull_request_review" -> "review";
            case DOCUMENT -> "document";
            case "chat.thread" -> "conversation";
            case CAPTURED_BOARD -> "design";
            default -> value;
        };
    }

    /** Whether a repository on a Git provider holds work of the kind. */
    public boolean isRepositoryWork() {
        return value.startsWith("scm.");
    }

    public static final String REPOSITORY = "scm.repository";

    public boolean isRepository() {
        return value.equals(REPOSITORY);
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
