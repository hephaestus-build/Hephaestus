package de.tum.cit.aet.hephaestus.practices.practice.settings;

import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/**
 * The transaction must have bound the workspace, or row security hides every row and refuses every write. Only
 * {@link #storedDefaults} answers without it.
 */
@Transactional(readOnly = true)
public interface PracticeSettingsRepository extends JpaRepository<PracticeSettings, Long> {
    Optional<PracticeSettings> findByWorkspaceId(long workspaceId);

    /**
     * The stored default of a workspace under any owner, because the transaction of a person's request or of a team's job
     * cannot also bind the workspace. Empty when the workspace is gone. The database function raises an error for a
     * workspace that has no settings.
     */
    @Query(value = """
        SELECT d.stored_mode AS mode, d.stored_work_copy AS workCopy
        FROM public.workspace_feedback_defaults(:workspaceId) d
        """, nativeQuery = true)
    Optional<StoredDefaults> storedDefaults(@Param("workspaceId") long workspaceId);

    interface StoredDefaults {
        /** Null when the workspace has no stored mode. */
        @Nullable
        String getMode();

        boolean getWorkCopy();
    }
}
