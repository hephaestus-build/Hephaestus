package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** The SQL of a person's places, which are account-owned under row-level security. */
@WorkspaceAgnostic(
        "A place belongs to its account; row-level security scopes it. A purge or a Slack disconnect erases only a Slack"
                + " place, and person erasure every place")
public interface MentorPlaceRepository extends Repository<MentorPlace, UUID> {
    String ACCOUNT_APP_PLACE = """
            p.account_id = :account AND p.kind = 'APP' AND (p.workspace_id IS NULL OR EXISTS (
                SELECT 1 FROM workspace w WHERE w.id = p.workspace_id AND w.status = 'PURGED'))
            """;

    /** The account's personal app place, which no workspace holds. */
    @Query(
            value = "SELECT id FROM mentor_place WHERE account_id = :account AND kind = 'APP' AND workspace_id IS NULL",
            nativeQuery = true)
    Optional<UUID> findPersonal(@Param("account") long account);

    /** The account's app place under the workspace mount. */
    @Query(value = """
            SELECT id FROM mentor_place WHERE account_id = :account AND kind = 'APP' AND workspace_id = :workspace
            """, nativeQuery = true)
    Optional<UUID> findInWorkspace(@Param("account") long account, @Param("workspace") long workspace);

    /** The app places visible from the account, including those kept after a workspace purge. */
    @Query(value = "SELECT p.id FROM mentor_place p WHERE " + ACCOUNT_APP_PLACE + " ORDER BY p.id", nativeQuery = true)
    List<UUID> findAccountAppPlaces(@Param("account") long account);

    /**
     * The owner lock orders the person's app messages across places, so a kept workspace question can use the same
     * cursor as a personal question. Slack messages take their next number from their own place.
     */
    @Query(value = """
            UPDATE mentor_place p SET last_seq = CASE WHEN p.kind = 'APP' THEN (
                SELECT max(other.last_seq) + 1 FROM mentor_place other
                WHERE other.account_id = :account AND other.kind = 'APP')
            ELSE p.last_seq + 1 END
            WHERE p.account_id = :account AND p.id = :place RETURNING p.last_seq
            """, nativeQuery = true)
    long nextSeq(@Param("account") long account, @Param("place") UUID place);

    /** The person's Slack DM or DM thread place, unless a writer created it first; {@link #findSlack} finds either. */
    @Modifying
    @Query(value = """
            INSERT INTO mentor_place(id, account_id, kind, workspace_id, binding_id, container_id, thread_root, created_at)
            VALUES (:id, :#{#p.account()}, :#{#p.kind()}, :#{#p.workspace()}, :#{#p.binding()}, :#{#p.container()},
                CAST(:#{#p.threadRoot()} AS varchar), clock_timestamp())
            ON CONFLICT ON CONSTRAINT uk_mentor_place_coordinates DO NOTHING
            """, nativeQuery = true)
    int insertSlack(@Param("id") UUID id, @Param("p") SlackPlace place);

    @Query(value = """
            SELECT id FROM mentor_place
            WHERE account_id = :#{#p.account()} AND kind = :#{#p.kind()} AND workspace_id = :#{#p.workspace()}
                AND binding_id = :#{#p.binding()} AND container_id = :#{#p.container()}
                AND thread_root IS NOT DISTINCT FROM CAST(:#{#p.threadRoot()} AS varchar)
            """, nativeQuery = true)
    Optional<UUID> findSlack(@Param("p") SlackPlace place);

    /** A person's Slack place by its coordinates: a DM has no thread root, and a DM thread has its root. */
    record SlackPlace(
            long account,
            String kind,
            long workspace,
            long binding,
            String container,
            @Nullable String threadRoot) {}

    /** Deletes the account's own place; each message goes with it. */
    @Modifying
    @Query(value = "DELETE FROM mentor_place WHERE account_id = :account AND id = :place", nativeQuery = true)
    int deleteOwn(@Param("account") long account, @Param("place") UUID place);

    // The released function keeps its Slack-only flag, so a server of the previous release still finds it.
    /** Every account's Slack places of the workspace; each message goes with its place, and an app place stays. */
    @Query(value = "SELECT public.mentor_erase_places(:workspace, true)", nativeQuery = true)
    int eraseSlack(@Param("workspace") long workspace);
}
