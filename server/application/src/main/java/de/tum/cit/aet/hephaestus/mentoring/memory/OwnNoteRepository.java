package de.tum.cit.aet.hephaestus.mentoring.memory;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.transaction.annotation.Transactional;

@WorkspaceAgnostic("The owner row policy scopes the note to its account")
@Transactional(readOnly = true)
interface OwnNoteRepository extends JpaRepository<OwnNote, UUID> {
    Optional<OwnNote> findByAccountId(long accountId);
}
