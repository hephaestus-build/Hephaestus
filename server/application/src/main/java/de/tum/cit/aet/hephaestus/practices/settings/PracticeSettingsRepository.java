package de.tum.cit.aet.hephaestus.practices.settings;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/** The transaction must have bound the workspace, or row security hides every row and refuses every write. */
public interface PracticeSettingsRepository extends JpaRepository<PracticeSettings, Long> {
    Optional<PracticeSettings> findByWorkspaceId(long workspaceId);
}
