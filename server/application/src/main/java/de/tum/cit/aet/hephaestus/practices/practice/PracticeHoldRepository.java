package de.tum.cit.aet.hephaestus.practices.practice;

import de.tum.cit.aet.hephaestus.practices.contract.PracticeLocks.HeldPractice;
import java.util.Optional;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

/** JPQL has no {@code FOR KEY SHARE}, which waits for a delete of the row and not for an edit. */
@Transactional(readOnly = true)
interface PracticeHoldRepository extends Repository<Practice, Long> {
    @Query(value = """
        SELECT slug AS "slug", kind AS "kind" FROM practice
         WHERE id = :practiceId AND workspace_id = :workspaceId AND state <> 'DRAFT' FOR KEY SHARE
        """, nativeQuery = true)
    Optional<HeldPractice> holdInUse(long workspaceId, long practiceId);
}
