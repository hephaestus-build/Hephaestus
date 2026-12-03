package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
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

    /** Takes the place's next message number under its row lock, which the place's other writers wait for. */
    @Query(value = """
            UPDATE mentor_place SET last_seq = last_seq + 1 WHERE account_id = :account AND id = :place
            RETURNING last_seq
            """, nativeQuery = true)
    long nextSeq(@Param("account") long account, @Param("place") UUID place);

    /** The person's Slack DM or DM thread place, unless a writer created it first; {@link #findSlack} finds either. */
    @Modifying
    @Query(value = """
            INSERT INTO mentor_place(id, account_id, kind, workspace_id, binding_id, container_id, thread_root, created_at)
            VALUES (:id, :account, :kind, :workspace, :binding, :container, CAST(:threadRoot AS varchar), clock_timestamp())
            ON CONFLICT ON CONSTRAINT uk_mentor_place_coordinates DO NOTHING
            """, nativeQuery = true)
    int insertSlack(
            @Param("id") UUID id,
            @Param("account") long account,
            @Param("kind") String kind,
            @Param("workspace") long workspace,
            @Param("binding") long binding,
            @Param("container") String container,
            @Param("threadRoot") @Nullable String threadRoot);

    @Query(value = """
            SELECT id FROM mentor_place
            WHERE account_id = :account AND kind = :kind AND workspace_id = :workspace AND binding_id = :binding
                AND container_id = :container AND thread_root IS NOT DISTINCT FROM CAST(:threadRoot AS varchar)
            """, nativeQuery = true)
    Optional<UUID> findSlack(
            @Param("account") long account,
            @Param("kind") String kind,
            @Param("workspace") long workspace,
            @Param("binding") long binding,
            @Param("container") String container,
            @Param("threadRoot") @Nullable String threadRoot);

    /** Every account's Slack places of the workspace; each message goes with its place, and an app place stays. */
    // The released function keeps its Slack-only flag, so a server of the previous release still finds it.
    @Query(value = "SELECT public.mentor_erase_places(:workspace, true)", nativeQuery = true)
    int eraseSlack(@Param("workspace") long workspace);
}
