package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;

@Entity
@Table(
        schema = "figma",
        name = "file_access",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uk_figma_file_access",
                        columnNames = {"workspace_id", "connection_id", "item_id", "figma_user_id"}))
class FigmaFileAccess {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private long id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Column(name = "connection_id", nullable = false)
    private long connectionId;

    @Column(name = "item_id", nullable = false)
    private long itemId;

    @Column(name = "identity_id", nullable = false)
    private long identityId;

    @Column(name = "figma_user_id", nullable = false)
    private String figmaUserId;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;
}
