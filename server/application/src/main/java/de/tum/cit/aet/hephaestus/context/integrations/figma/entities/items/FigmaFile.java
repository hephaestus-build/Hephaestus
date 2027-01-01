package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

@Entity
@Table(
        schema = "figma",
        name = "file",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_figma_file",
                    columnNames = {"workspace_id", "connection_id", "item_id"})
        })
class FigmaFile {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private long id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Column(name = "connection_id", nullable = false)
    private long connectionId;

    @Column(name = "item_id", nullable = false)
    private long itemId;

    @Column(name = "selection_id", nullable = false)
    private UUID selectionId;

    @Column(nullable = false, columnDefinition = "text")
    private String name;

    @Column(name = "editor_type", nullable = false)
    private String editorType;

    @Column(nullable = false)
    private String version;

    @Column(name = "version_author_subject")
    private @Nullable String versionAuthor;

    @Column(name = "comments_checked_at", nullable = false)
    private Instant commentsCheckedAt;

    @Column(name = "reported_version", nullable = false)
    private String reportedVersion;

    @Column(name = "last_touched_at", nullable = false)
    private Instant lastTouchedAt;

    @Column(nullable = false)
    private long revision;
}
