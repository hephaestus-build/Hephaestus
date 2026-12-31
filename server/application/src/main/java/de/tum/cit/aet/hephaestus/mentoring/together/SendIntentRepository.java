package de.tum.cit.aet.hephaestus.mentoring.together;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface SendIntentRepository extends Repository<SendIntent, SendIntent.Id> {
    SendIntent save(SendIntent intent);

    @Query("""
            SELECT s FROM SendIntent s
            WHERE s.workspaceId = :workspaceId AND s.id.itemId = :itemId AND s.id.key = :key
            """)
    Optional<SendIntent> find(
            @Param("workspaceId") long workspaceId, @Param("itemId") long itemId, @Param("key") String key);

    @Query("SELECT s FROM SendIntent s WHERE s.workspaceId = :workspaceId AND s.id.itemId = :itemId")
    List<SendIntent> of(@Param("workspaceId") long workspaceId, @Param("itemId") long itemId);

    /** The key of a send is the key of its action, which is unique in the workspace. */
    @Query("SELECT s FROM SendIntent s WHERE s.workspaceId = :workspaceId AND s.id.key = :key")
    Optional<SendIntent> findByKey(@Param("workspaceId") long workspaceId, @Param("key") String key);
}
