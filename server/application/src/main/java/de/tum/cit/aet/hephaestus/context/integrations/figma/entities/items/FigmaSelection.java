package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
        schema = "figma",
        name = "selection",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_figma_selection",
                    columnNames = {"workspace_id", "connection_id", "scope"}),
            @UniqueConstraint(
                    name = "uk_figma_selection_id",
                    columnNames = {"workspace_id", "connection_id", "id"})
        })
class FigmaSelection {
    @Id
    private UUID id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Column(name = "connection_id", nullable = false)
    private long connectionId;

    @Column(nullable = false)
    private String scope;

    @Column(name = "workspace_visible", nullable = false)
    private boolean workspaceVisible;

    @Column(nullable = false, columnDefinition = "text")
    private String name;

    @Column(name = "synced_at", nullable = false)
    private Instant syncedAt;
}
