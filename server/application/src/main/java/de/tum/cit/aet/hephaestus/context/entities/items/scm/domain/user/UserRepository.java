package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user;

import de.tum.cit.aet.hephaestus.accounts.access.CurrentScmIdentityHolder;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ProviderLogin;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
public interface UserRepository extends JpaRepository<User, Long> {
    interface IdentityProfileView {
        long getId();

        long getServerId();

        long getNativeId();

        String getLogin();

        @Nullable
        String getDisplayName();

        String getAvatarUrl();

        String getProfileUrl();
    }

    @Query("""
        SELECT u.id AS id, u.serverId AS serverId, u.nativeId AS nativeId, u.login AS login,
               u.name AS displayName, u.avatarUrl AS avatarUrl, u.htmlUrl AS profileUrl
        FROM User u WHERE u.serverId IN :serverIds AND u.nativeId IN :nativeIds
        """)
    List<IdentityProfileView> findIdentityProfiles(
            @Param("serverIds") Collection<Long> serverIds, @Param("nativeIds") Collection<Long> nativeIds);

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.platform.privacy.spi.ProviderLogin(u.serverId, u.nativeId, u.login)
        FROM User u WHERE u.id IN :ids
        """)
    List<ProviderLogin> findProviderLogins(@Param("ids") Collection<Long> ids);

    @Query("""
            SELECT u
            FROM User u
            WHERE LOWER(u.login) = LOWER(:login)
            ORDER BY u.id
        """)
    List<User> findAllByLogin(@Param("login") String login);

    /**
     * Finds a user by login. If multiple providers have the same login, returns the first match.
     */
    default Optional<User> findByLogin(String login) {
        List<User> users = findAllByLogin(login);
        return users.isEmpty() ? Optional.empty() : Optional.of(users.get(0));
    }

    @Query("""
            SELECT u
            FROM User u
            WHERE LOWER(u.login) = LOWER(:login)
              AND u.serverId = :serverId
        """)
    Optional<User> findByLoginAndServerId(@Param("login") String login, @Param("serverId") Long serverId);

    @Query("""
            SELECT u
            FROM User u
            WHERE LOWER(u.email) = LOWER(:email)
              AND u.serverId = :serverId
            ORDER BY u.id
        """)
    List<User> findAllByEmailAndServerId(@Param("email") String email, @Param("serverId") Long serverId);

    @Query("""
            SELECT u.id
            FROM User u
            WHERE u.nativeId = :nativeId
              AND u.serverId = :serverId
        """)
    Optional<Long> findIdByNativeIdAndServerId(@Param("nativeId") Long nativeId, @Param("serverId") Long serverId);

    /** Only a verified actor pinned by the workspace boundary or a non-HTTP caller identifies the developer. */
    default Optional<User> getCurrentUser() {
        return CurrentScmIdentityHolder.getUserId().flatMap(this::findById);
    }

    Optional<User> findByNativeIdAndServerId(Long nativeId, Long serverId);

    /** The human users of the provider with these native ids. */
    @Query("""
        SELECT u.id FROM User u
        WHERE u.serverId = :serverId AND u.nativeId IN :nativeIds
            AND u.type = de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.User$Type.USER
        """)
    List<Long> findHumanIdsByServerIdAndNativeIds(
            @Param("serverId") long serverId, @Param("nativeIds") Collection<Long> nativeIds);

    /**
     * The human actors behind an account's enabled links to a git provider, in the order of the link keys. A link with a
     * team key or a non-numeric subject, or one whose actor has not synced yet, has no row. The guarded cast keeps a
     * non-numeric subject from failing the query. The view of Accounts holds only enabled links, so the partial index on
     * the account's links serves it.
     */
    @NativeQuery("""
        SELECT u.id, p.id, p.type, p.server_url, CAST(u.native_id AS text), u.login, COALESCE(u.name, u.login), true
        FROM standing_link_view l
        JOIN integration_server_view p ON p.id = l.server_id
        JOIN "user" u ON u.server_id = l.server_id
            AND u.native_id = CASE
                WHEN l.provider_user_key ~ '^[0-9]+$' AND length(l.provider_user_key) <= 18
                    THEN CAST(l.provider_user_key AS bigint)
                END
        WHERE l.account_id = :accountId AND l.provider_team_id = '' AND u.type = 'USER'
        ORDER BY l.link_id
        """)
    List<GitProviderRegistry.ActorProfile> findAccountActors(@Param("accountId") long accountId);

    /**
     * Try to acquire a transaction-scoped advisory lock on the given login.
     * <p>
     * The lock key is derived from {@code hashtext(serverId || ':' || LOWER(login))}, so only
     * operations on the same provider instance and (case-insensitive) login contend.
     *
     * @return true if the lock was acquired, false if another transaction holds it
     */
    @Query(
            value = "SELECT pg_try_advisory_xact_lock(hashtext(CONCAT(:serverId\\:\\:text, ':', LOWER(:login))))",
            nativeQuery = true)
    boolean tryAcquireLoginLock(@Param("login") String login, @Param("serverId") Long serverId);

    /** Serializes login checks, reassignment and upsert for a provider within the same transaction. */
    @Query(
            value = "SELECT pg_advisory_xact_lock(hashtext(CONCAT(:serverId\\:\\:text, ':', LOWER(:login))))",
            nativeQuery = true)
    void acquireLoginLock(@Param("login") String login, @Param("serverId") Long serverId);

    /**
     * Releases a login reassigned by current provider evidence. Requires {@link #acquireLoginLock};
     * saved signup metadata is not sufficient evidence to rename another actor. An erased claimant is no evidence: the
     * statement checks the claimant again, so an erasure that commits after the caller's check renames nobody (#6185).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        UPDATE "user" SET login = 'RENAMED_' || id
        WHERE LOWER("user".login) = LOWER(:login)
          AND "user".native_id != :nativeId
          AND "user".server_id = :serverId
          AND NOT public.person_identity_erased(:serverId, CAST(:nativeId AS text), '')
        """, nativeQuery = true)
    void freeLoginConflicts(
            @Param("login") String login, @Param("nativeId") Long nativeId, @Param("serverId") Long serverId);

    /**
     * Stores the tombstone of an erased person whom the mirror does not hold yet. An item that names them as author then
     * names this row, and the item's erasure trigger removes their text as it does for every other erased person: with
     * no row, the item would keep their text under no author (#6208). The insert trigger gives the row its tombstone, so
     * the statement sends no profile value. It stores nothing for an identity that is not erased, also when the
     * restriction changed after the caller's check, and it leaves a stored row alone.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        INSERT INTO "user" (native_id, server_id, login, avatar_url, html_url, type)
        SELECT :nativeId, :serverId, 'erased', '', '', 'USER'
        WHERE public.person_identity_erased(:serverId, CAST(:nativeId AS text), '')
        ON CONFLICT (server_id, native_id) DO NOTHING
        """, nativeQuery = true)
    void storeErasedTombstone(@Param("nativeId") long nativeId, @Param("serverId") long serverId);

    /**
     * Upserts by immutable provider/native id. Acquire the login lock first and either reject a
     * conflicting login or release it using current provider evidence; never infer reassignment from saved metadata.
     * {@code type} is the account type the caller knows; {@code null} leaves a stored row's type as it is, and a new
     * row is a {@code USER}.
     */
    default void upsertUser(
            Long nativeId,
            Long serverId,
            String login,
            @Nullable String name,
            @Nullable String avatarUrl,
            @Nullable String htmlUrl,
            @Nullable String type,
            @Nullable String email,
            @Nullable Instant createdAt,
            @Nullable Instant updatedAt) {
        upsertUser(
                nativeId,
                serverId,
                login,
                name,
                avatarUrl,
                htmlUrl,
                type,
                type != null ? type : User.Type.USER.name(),
                email,
                createdAt,
                updatedAt);
    }

    /**
     * {@link #upsertUser(Long, Long, String, String, String, String, String, String, Instant, Instant)} for a caller
     * that has a better guess than {@code USER} for an account it does not know the type of: {@code insertType} applies
     * only to a row this statement creates, so a guess never overwrites a stored type. A {@code null} {@code type}
     * keeps a stored row's type in the same statement. The update names the values the caller sent, not
     * {@code EXCLUDED}: the erasure trigger has already given an erased person's proposed row its tombstone, and the
     * update must judge the caller's values against the stored row (#6185).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        INSERT INTO "user" (native_id, server_id, login, name, avatar_url, html_url, type, email, created_at, updated_at)
        VALUES (:nativeId, :serverId, :login, :name, :avatarUrl, :htmlUrl, COALESCE(CAST(:type AS VARCHAR), :insertType),
                :email, :createdAt, :updatedAt)
        ON CONFLICT (server_id, native_id) DO UPDATE SET
            login = :login,
            name = COALESCE(CAST(:name AS VARCHAR), "user".name),
            avatar_url = :avatarUrl,
            html_url = :htmlUrl,
            type = COALESCE(CAST(:type AS VARCHAR), "user".type),
            email = COALESCE(CAST(:email AS VARCHAR), "user".email),
            created_at = COALESCE(EXCLUDED.created_at, "user".created_at),
            updated_at = COALESCE(EXCLUDED.updated_at, "user".updated_at)
        """, nativeQuery = true)
    void upsertUser(
            @Param("nativeId") Long nativeId,
            @Param("serverId") Long serverId,
            @Param("login") String login,
            @Param("name") @Nullable String name,
            @Param("avatarUrl") @Nullable String avatarUrl,
            @Param("htmlUrl") @Nullable String htmlUrl,
            @Param("type") @Nullable String type,
            @Param("insertType") String insertType,
            @Param("email") @Nullable String email,
            @Param("createdAt") @Nullable Instant createdAt,
            @Param("updatedAt") @Nullable Instant updatedAt);

    /**
     * Backfills the email of the user with this provider and native ID, only when the current value is NULL. The
     * native ID names the row: a login can belong to another person by now (#6185).
     * <p>
     * Used by the GitLab commit→MR linker to enrich identities whose primary
     * email was not populated during the user sync (e.g. TUM accounts whose
     * {@code publicEmail} is hidden but whose commit identity reveals an
     * institutional address). Never overwrites an existing email.
     *
     * @return whether the row now holds the email: empty when the user already has one, and {@code false} when the
     *     erasure trigger kept a restricted person's email empty, also if the erasure committed after the caller's check
     */
    @Transactional
    @Query(value = """
            UPDATE "user" SET email = :email
             WHERE native_id = :nativeId AND server_id = :serverId AND email IS NULL
            RETURNING email IS NOT NULL
            """, nativeQuery = true)
    Optional<Boolean> backfillEmailIfNull(
            @Param("nativeId") long nativeId, @Param("serverId") long serverId, @Param("email") String email);
}
