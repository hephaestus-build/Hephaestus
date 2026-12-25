package de.tum.cit.aet.hephaestus.practices.settings;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** What a workspace stores about its practices as a whole. Every workspace has one row. It names no person. */
@Entity
@Table(name = "practice_settings")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PracticeSettings {

    @Id
    @Column(name = "workspace_id")
    private Long workspaceId;

    /** Null until the first save, so the repository inserts a new row and never merges it. */
    @Version
    @Column(nullable = false)
    private @Nullable Long version;

    /** When the workspace got its copy of the catalog. Null: it never got one. */
    @Column(name = "catalog_installed_at")
    private @Nullable Instant catalogInstalledAt;

    public PracticeSettings(long workspaceId) {
        this.workspaceId = workspaceId;
    }

    public void catalogInstalled(Instant at) {
        catalogInstalledAt = at;
    }
}
