package de.tum.cit.aet.hephaestus.practices.practice.settings;

import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.spi.WorkspaceReviewDefaults;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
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

    /** The stored mode of every practice and group that sets none. Null uses Automatic with the work copy off. */
    @Enumerated(EnumType.STRING)
    @Column(name = "default_feedback_mode", length = 16)
    private @Nullable FeedbackMode defaultFeedbackMode;

    /**
     * Whether a copy may appear on the work for a practice that follows the default. False keeps Results and the
     * private destinations.
     */
    @ColumnDefault("false")
    @Column(name = "work_copy_enabled", nullable = false)
    private boolean workCopyEnabled;

    public PracticeSettings(long workspaceId) {
        this.workspaceId = workspaceId;
    }

    public static PracticeSettings forNewTeamWorkspace(long workspaceId) {
        var settings = new PracticeSettings(workspaceId);
        settings.defaultFeedbackMode = FeedbackMode.AUTOMATIC;
        settings.workCopyEnabled = true;
        return settings;
    }

    public void catalogInstalled(Instant at) {
        catalogInstalledAt = at;
    }

    /**
     * Applies one change to the default. The reset comes first, so one change can reset the default and choose a new one.
     *
     * @param reset clears the mode and stores the copy off, because a workspace without a default posts nothing on the
     *     work
     * @param mode the new mode, or null to leave it. It never turns the copy on.
     * @param workCopy the new switch, or null to leave it. Turned on without a stored mode, it stores the mode that was
     *     already in force, because a copy follows a stored mode.
     */
    void changeDefault(boolean reset, @Nullable FeedbackMode mode, @Nullable Boolean workCopy) {
        if (reset) {
            defaultFeedbackMode = null;
            workCopyEnabled = false;
        }
        if (mode != null) defaultFeedbackMode = mode;
        if (workCopy == null) return;
        workCopyEnabled = workCopy;
        if (workCopy && defaultFeedbackMode == null) {
            defaultFeedbackMode = WorkspaceReviewDefaults.UNSET.defaultFeedbackMode();
        }
    }
}
