package de.tum.cit.aet.hephaestus.accounts.account.restore;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Optional;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

@WorkspaceAgnostic("One row for the whole instance: a CHECK allows only id = 1, and the row names no workspace")
@Transactional(readOnly = true)
interface DatabaseRestoreRepository extends Repository<DatabaseRestore, Long> {
    /** The last restore of the database, or empty when the instance was never restored. */
    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.accounts.account.restore.LastRestore(r.restoredAt, r.restorePoint)
            FROM DatabaseRestore r WHERE r.id = 1
            """)
    Optional<LastRestore> findLast();
}
