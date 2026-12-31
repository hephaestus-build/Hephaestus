package de.tum.cit.aet.hephaestus.mentoring.memory;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

@WorkspaceAgnostic("The owner row policy scopes the preferences to their account")
interface FeedbackPreferenceRepository extends JpaRepository<FeedbackPreference, UUID> {
    List<FeedbackPreference> findByAccountIdOrderById(long accountId);
}
