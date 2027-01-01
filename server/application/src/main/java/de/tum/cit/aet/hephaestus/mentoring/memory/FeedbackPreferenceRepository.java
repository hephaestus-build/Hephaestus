package de.tum.cit.aet.hephaestus.mentoring.memory;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.transaction.annotation.Transactional;

@WorkspaceAgnostic("The owner row policy scopes the preferences to their account")
@Transactional(readOnly = true)
interface FeedbackPreferenceRepository extends JpaRepository<FeedbackPreference, UUID> {
    List<FeedbackPreference> findByAccountIdOrderById(long accountId);
}
