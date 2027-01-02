package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.planning;

import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import lombok.AllArgsConstructor;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

/** GitHub node IDs identify a copy only inside its workspace and connection. */
public final class GitHubPlanning {
    public static final PartType STATUS = PartType.of("github.status_update");
    public static final PartType VIEW = PartType.of("github.view");

    /** The data types of the fields whose values belong to the Project. The member item holds each other value. */
    public static final Set<String> VALUES =
            Set.of("DATE", "TEXT", "NUMBER", "ITERATION", "SINGLE_SELECT", "MULTI_SELECT");

    private GitHubPlanning() {}

    @Embeddable
    record Node(
            long workspaceId,
            long connectionId,
            @Column(nullable = false) String id) {}

    @Entity(name = "GitHubDiscussionTopic")
    @Table(schema = "github", name = "discussion")
    @NoArgsConstructor
    @AllArgsConstructor
    static class Discussion {
        @EmbeddedId
        Node key;

        long itemId;
        int number;

        @Nullable
        String authorSubject;

        @Column(columnDefinition = "text")
        @Nullable
        String title;

        @Column(columnDefinition = "text")
        @Nullable
        String body;

        @Column(nullable = false)
        String categoryId;

        @Column(nullable = false)
        String category;

        boolean answerable;

        @Nullable
        String answerId;

        @Nullable
        String chosenBySubject;

        @Nullable
        Instant answerChosenAt;

        boolean closed;

        @Column(nullable = false)
        Instant createdAt;

        @Column(nullable = false)
        Instant updatedAt;

        @Column(nullable = false)
        Instant observedAt;

        @Column(columnDefinition = "text", nullable = false)
        String url;
    }

    @Embeddable
    record LabelKey(
            long workspaceId,
            long connectionId,
            @Column(nullable = false) String discussionId,
            long labelId) {}

    @Entity(name = "GitHubDiscussionLabel")
    @Table(schema = "github", name = "discussion_label")
    @NoArgsConstructor
    @AllArgsConstructor
    static class DiscussionLabel {
        @EmbeddedId
        LabelKey key;
    }

    @Entity(name = "GitHubDiscussionComment")
    @Table(schema = "github", name = "discussion_comment")
    @NoArgsConstructor
    @AllArgsConstructor
    static class Comment {
        @EmbeddedId
        Node key;

        long itemId;

        @Nullable
        String parentId;

        @Nullable
        Instant deletedAt;

        @Nullable
        String authorSubject;

        @Column(columnDefinition = "text")
        @Nullable
        String body;

        @Column(nullable = false)
        Instant createdAt;

        @Column(nullable = false)
        Instant updatedAt;

        @Column(columnDefinition = "text", nullable = false)
        String url;
    }

    @Entity(name = "GitHubProject")
    @Table(schema = "github", name = "project")
    @NoArgsConstructor
    @AllArgsConstructor
    static class Project {
        @EmbeddedId
        Node key;

        long itemId;

        @Column(nullable = false)
        String ownerId;

        int number;

        @Nullable
        String creatorSubject;

        @Column(columnDefinition = "text")
        @Nullable
        String title;

        @Column(columnDefinition = "text")
        @Nullable
        String description;

        @Column(columnDefinition = "text")
        @Nullable
        String readme;

        boolean closed;

        @Column(nullable = false)
        Instant createdAt;

        @Column(nullable = false)
        Instant updatedAt;

        @Column(nullable = false)
        Instant observedAt;

        @Column(columnDefinition = "text", nullable = false)
        String url;
    }

    @Entity(name = "GitHubProjectItem")
    @Table(schema = "github", name = "project_item")
    @NoArgsConstructor
    @AllArgsConstructor
    static class Membership {
        @EmbeddedId
        Node key;

        long itemId;
        long memberItemId;
        boolean archived;

        @Column(nullable = false)
        Instant updatedAt;
    }

    @Entity(name = "GitHubProjectField")
    @Table(schema = "github", name = "project_field")
    @NoArgsConstructor
    @AllArgsConstructor
    static class Field {
        @EmbeddedId
        Node key;

        long itemId;

        @Column(nullable = false)
        String name;

        @Column(nullable = false)
        String dataType;

        @Nullable
        String issueFieldId;
    }

    /** GitHub option and iteration IDs are local to the field. */
    @Embeddable
    record ChoiceKey(
            long workspaceId,
            long connectionId,
            @Column(nullable = false) String fieldId,
            @Column(nullable = false) String id) {}

    @Entity(name = "GitHubProjectChoice")
    @Table(schema = "github", name = "project_field_option")
    @NoArgsConstructor
    @AllArgsConstructor
    static class Choice {
        @EmbeddedId
        ChoiceKey key;

        @Column(nullable = false)
        String name;

        @Nullable
        LocalDate startDate;

        @Nullable
        Integer duration;
    }

    /** An option or an iteration with the name that it had when the value was read. */
    record Option(String id, String name) {}

    @Entity(name = "GitHubProjectFieldValue")
    @Table(schema = "github", name = "project_field_value")
    @NoArgsConstructor
    @AllArgsConstructor
    static class Value {
        @EmbeddedId
        Node key;

        @Column(nullable = false)
        String membershipId;

        @Column(nullable = false)
        String fieldId;

        @Nullable
        String creatorSubject;

        @Column(columnDefinition = "text")
        @Nullable
        String textValue;

        @Nullable
        @Column(columnDefinition = "numeric")
        BigDecimal numberValue;

        @Nullable
        LocalDate dateValue;

        /** What the person chose in a field with options or iterations. */
        @Nullable
        @JdbcTypeCode(SqlTypes.JSON)
        List<Option> options;

        @Column(nullable = false)
        Instant updatedAt;
    }

    @Entity(name = "GitHubProjectStatusUpdate")
    @Table(schema = "github", name = "project_status_update")
    @NoArgsConstructor
    @AllArgsConstructor
    static class Update {
        @EmbeddedId
        Node key;

        long itemId;

        @Nullable
        String creatorSubject;

        @Column(columnDefinition = "text")
        @Nullable
        String body;

        @Nullable
        String status;

        @Nullable
        LocalDate startDate;

        @Nullable
        LocalDate targetDate;

        @Column(nullable = false)
        Instant createdAt;

        @Column(nullable = false)
        Instant updatedAt;
    }
}
