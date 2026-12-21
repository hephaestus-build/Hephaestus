package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.mentor.spi.Route;
import de.tum.cit.aet.hephaestus.mentor.spi.Transport;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** The SQL of a person's places, which are account-owned under row-level security. */
@WorkspaceAgnostic("A place belongs to its account; row-level security scopes it, and the owner function purges it")
public interface MentorPlaceRepository extends Repository<MentorPlace, UUID> {
    /** A Slack place follows the receipt's verified thread root. An app place has only its optional workspace. */
    record Coordinates(
            MentorPlace.Kind kind,
            @Nullable Long workspace,
            @Nullable Long binding,
            @Nullable String container,
            @Nullable String root) {
        static Coordinates of(Route route, @Nullable Long appWorkspace) {
            if (route.transport() == Transport.APP) {
                return new Coordinates(MentorPlace.Kind.APP, appWorkspace, null, null, null);
            }
            return new Coordinates(
                    route.outboundParent() == null ? MentorPlace.Kind.SLACK_DM : MentorPlace.Kind.SLACK_DM_THREAD,
                    route.workspaceId(),
                    route.connectionId(),
                    route.channelId(),
                    route.outboundParent());
        }
    }

    @Modifying
    @Query(value = """
            INSERT INTO mentor_place(id, account_id, kind, workspace_id, binding_id, container_id, thread_root,
                                     created_at)
            VALUES (:id, :account, :#{#p.kind().name()}, :#{#p.workspace()}, :#{#p.binding()}, :#{#p.container()},
                    :#{#p.root()}, :now)
            ON CONFLICT ON CONSTRAINT uk_mentor_place_coordinates DO NOTHING
            """, nativeQuery = true)
    int insertPlace(
            @Param("id") UUID id,
            @Param("account") long account,
            @Param("p") Coordinates place,
            @Param("now") Instant now);

    /** A missing coordinate is a value in the place key. A replay keeps the first answer and its id. */
    @Modifying
    @Query(value = """
            WITH place AS (
                UPDATE mentor_place SET last_seq = last_seq + 1
                 WHERE account_id = :account AND kind = :#{#p.kind().name()}
                   AND workspace_id IS NOT DISTINCT FROM :#{#p.workspace()}
                   AND binding_id IS NOT DISTINCT FROM :#{#p.binding()}
                   AND container_id IS NOT DISTINCT FROM :#{#p.container()}
                   AND thread_root IS NOT DISTINCT FROM :#{#p.root()}
                   AND NOT EXISTS (SELECT 1 FROM mentor_message
                                    WHERE account_id = :account AND request_id = :request AND kind = 'ANSWER')
                RETURNING id, last_seq)
            INSERT INTO mentor_message(id, account_id, place_id, owner_kind, kind, native_id, request_id, seq, text,
                                       created_at)
            SELECT :id, :account, place.id, 'PERSONAL', 'ANSWER', CAST(:id AS text), :request, place.last_seq, :text, :now
              FROM place
            ON CONFLICT ON CONSTRAINT uk_mentor_message_request DO NOTHING
            """, nativeQuery = true)
    int insertAnswer(
            @Param("id") UUID id,
            @Param("account") long account,
            @Param("p") Coordinates place,
            @Param("request") UUID request,
            @Param("text") String text,
            @Param("now") Instant now);

    /** The account's personal app place, which no workspace holds. */
    @Query(
            value = "SELECT id FROM mentor_place WHERE account_id = :account AND kind = 'APP' AND workspace_id IS NULL",
            nativeQuery = true)
    Optional<UUID> findPersonal(@Param("account") long account);

    /** Takes the place's next message number, under its row lock. */
    @Query(value = """
            UPDATE mentor_place SET last_seq = last_seq + 1
             WHERE account_id = :account AND id = :place RETURNING last_seq
            """, nativeQuery = true)
    long nextSeq(@Param("account") long account, @Param("place") UUID place);

    /** The account's app place under the workspace mount. */
    @Query(value = """
            SELECT id FROM mentor_place WHERE account_id = :account AND kind = 'APP' AND workspace_id = :workspace
            """, nativeQuery = true)
    Optional<UUID> findInWorkspace(@Param("account") long account, @Param("workspace") long workspace);

    /** Every account's places of the workspace, or only its Slack places; each message goes with its place. */
    @Query(value = "SELECT public.mentor_erase_places(:workspace, :slackOnly)", nativeQuery = true)
    int erase(@Param("workspace") long workspace, @Param("slackOnly") boolean slackOnly);

    /** Deletes up to {@code limit} messages of any account older than {@code before}, each question with its answer. */
    @Query(value = "SELECT public.mentor_expire_messages(:before, :limit)", nativeQuery = true)
    int expireMessages(@Param("before") Instant before, @Param("limit") int limit);
}
