package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
interface SendIntentRepository extends Repository<SendIntent, SendIntent.Id> {
    @Transactional
    SendIntent save(SendIntent intent);

    @Query("""
            SELECT s FROM SendIntent s
            WHERE s.workspaceId = :workspaceId AND s.id.itemId = :itemId AND s.id.key = :key
            """)
    Optional<SendIntent> find(
            @Param("workspaceId") long workspaceId, @Param("itemId") long itemId, @Param("key") String key);

    @Query("SELECT s FROM SendIntent s WHERE s.workspaceId = :workspaceId AND s.id.itemId = :itemId")
    List<SendIntent> of(@Param("workspaceId") long workspaceId, @Param("itemId") long itemId);

    @Query("SELECT COUNT(s) FROM SendIntent s WHERE s.workspaceId = :workspaceId AND s.state = :state")
    int countIn(@Param("workspaceId") long workspaceId, @Param("state") Intent.State state);

    /**
     * The key of a send is the key of its action, which is unique in the workspace. It gives values and no entity: the
     * caller has no lock yet, and an entity that it loads now would hide from a later {@link #find} what a step changed
     * in between.
     */
    @Query("""
            SELECT s.id.itemId AS itemId, s.kind AS kind, s.covers AS covers FROM SendIntent s
            WHERE s.workspaceId = :workspaceId AND s.id.key = :key
            """)
    Optional<Values> values(@Param("workspaceId") long workspaceId, @Param("key") String key);

    interface Values {
        long getItemId();

        Intent.Kind getKind();

        String[] getCovers();
    }
}
