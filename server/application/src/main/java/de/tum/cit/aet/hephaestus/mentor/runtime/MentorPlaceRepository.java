package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import java.util.Optional;
import java.util.UUID;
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

    /** Every account's Slack places of the workspace; each message goes with its place, and an app place stays. */
    // The released function keeps its Slack-only flag, so a server of the previous release still finds it.
    @Query(value = "SELECT public.mentor_erase_places(:workspace, true)", nativeQuery = true)
    int eraseSlack(@Param("workspace") long workspace);
}
