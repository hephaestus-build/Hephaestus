package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.hibernate.jpa.HibernateHints;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
public interface MembershipRepository extends JpaRepository<Membership, Membership.Id> {
    interface EmergencyRoute {
        long getOrganizationId();

        String getHost();

        long getGrantId();

        String getOrganizationName();

        Instant getExpiresAt();
    }

    @Query(value = """
            SELECT organization_id AS "organizationId", host, grant_id AS "grantId",
                   organization_name AS "organizationName", expires_at AS "expiresAt"
              FROM emergency_route(:workspaceId, :accountId)
            """, nativeQuery = true)
    Optional<EmergencyRoute> emergencyRoute(long workspaceId, long accountId);

    String CURRENT_GRANT = """
            SELECT id FROM emergency_access
             WHERE workspace_id = :workspaceId AND instance_admin_id = :accountId
               AND ended_at IS NULL AND expires_at > clock_timestamp()
               AND EXISTS (SELECT FROM emergency_route(:workspaceId, :accountId) r WHERE r.grant_id=emergency_access.id)
            """;

    @Query(value = CURRENT_GRANT, nativeQuery = true)
    Optional<Long> currentEmergencyAccess(long workspaceId, long accountId);

    /** A concurrent revocation waits for the effect, or commits first and this read returns no grant. */
    @Query(value = CURRENT_GRANT + " FOR SHARE", nativeQuery = true)
    Optional<Long> holdEmergencyAccess(long workspaceId, long accountId);

    /**
     * The native query sees the pending changes of these tables. Hibernate cannot see the tables behind a view of
     * Accounts, and without query spaces it flushes the whole session.
     */
    @QueryHints({
        @QueryHint(name = HibernateHints.HINT_NATIVE_SPACES, value = "membership"),
        @QueryHint(name = HibernateHints.HINT_NATIVE_SPACES, value = "account")
    })
    @Target(ElementType.METHOD)
    @Retention(RetentionPolicy.RUNTIME)
    @interface FlushesMembershipsAndAccounts {}

    List<Membership> findByWorkspace_Id(Long workspaceId);

    boolean existsByWorkspace_IdAndId_AccountIdAndLeftAtIsNull(long workspaceId, long accountId);

    /** The role of a standing membership, from the database: an entity that the transaction holds can be older. */
    @Query("""
        SELECT m.role FROM Membership m
        WHERE m.workspace.id = :workspaceId AND m.id.accountId = :accountId AND m.leftAt IS NULL
        """)
    Optional<WorkspaceRole> findStandingRole(
            @Param("workspaceId") long workspaceId, @Param("accountId") long accountId);

    @Query(
            "SELECT m.id.accountId FROM Membership m WHERE m.workspace.id = :workspaceId AND m.leftAt IS NULL ORDER BY m.id.accountId")
    List<Long> findCurrentAccountIds(@Param("workspaceId") long workspaceId);

    @FlushesMembershipsAndAccounts
    @Query(value = """
        SELECT m.account_id FROM membership m JOIN account_view a ON a.account_id = m.account_id
        WHERE m.workspace_id = :workspaceId AND m.left_at IS NULL AND NOT m.hidden
          AND a.status IN ('ACTIVE', 'UNCLAIMED')
        ORDER BY m.account_id
        """, nativeQuery = true)
    List<Long> findDirectoryAccountIds(@Param("workspaceId") long workspaceId);

    /** Whoever the workspace hides, also after they left or if they never joined. */
    @Query("SELECT m.id.accountId FROM Membership m WHERE m.workspace.id = :workspaceId AND m.hidden = true")
    Set<Long> findHiddenAccountIds(@Param("workspaceId") long workspaceId);

    /** The accounts that are or were members. A contributor who only was hidden never was one. */
    @Query(
            "SELECT m.id.accountId FROM Membership m WHERE m.workspace.id = :workspaceId AND m.joinedAt IS NOT NULL ORDER BY m.id.accountId")
    List<Long> findAccountIdsEverJoined(@Param("workspaceId") long workspaceId);

    @Query(
            "SELECT m.id.accountId FROM Membership m WHERE m.workspace.id = :workspaceId AND m.reviewSelected = true ORDER BY m.id.accountId")
    List<Long> findSelectedAccountIds(@Param("workspaceId") long workspaceId);

    @Query("""
        SELECT m FROM Membership m WHERE m.workspace.id = :workspaceId
          AND (m.reviewSelected = true OR m.id.accountId IN :accountIds)
        """)
    List<Membership> findReviewSelectionMembers(
            @Param("workspaceId") long workspaceId, @Param("accountIds") Collection<Long> accountIds);

    @FlushesMembershipsAndAccounts
    @Query(value = """
        SELECT m.account_id FROM membership m JOIN account_view a ON a.account_id = m.account_id
        WHERE m.workspace_id = :workspaceId AND m.left_at IS NULL
          AND a.status <> 'DELETED'
        ORDER BY m.account_id
        """, nativeQuery = true)
    List<Long> findAccountIdsToRedact(@Param("workspaceId") long workspaceId);

    @FlushesMembershipsAndAccounts
    @Query(value = """
        SELECT m.account_id FROM membership m JOIN account_view a ON a.account_id = m.account_id
        WHERE m.workspace_id = :workspaceId AND m.left_at IS NULL
          AND m.role IN ('ADMIN', 'OWNER') AND a.status = 'ACTIVE'
        ORDER BY m.account_id
        """, nativeQuery = true)
    List<Long> findAdministratorAccountIds(@Param("workspaceId") long workspaceId);

    /** The current owners whose account is active, so who can act as an owner; the longest-standing first. */
    @FlushesMembershipsAndAccounts
    @Query(value = """
        SELECT m.account_id FROM membership m JOIN account_view a ON a.account_id = m.account_id
        WHERE m.workspace_id = :workspaceId AND m.left_at IS NULL
          AND m.role = 'OWNER' AND a.status = 'ACTIVE'
        ORDER BY m.joined_at, m.account_id
        """, nativeQuery = true)
    List<Long> findOwnerAccountIds(@Param("workspaceId") long workspaceId);

    record WorkspaceOwner(Long workspaceId, Long accountId) {}

    /** The current owners of every team workspace, the longest-standing first, whatever the state of the account. */
    @WorkspaceAgnostic("An instance admin sees who owns each workspace")
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipRepository$WorkspaceOwner(
            m.workspace.id, m.id.accountId)
        FROM Membership m
        WHERE m.leftAt IS NULL AND m.role = de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole.OWNER
          AND m.workspace.kind = de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceKind.TEAM
        ORDER BY m.joinedAt, m.id.accountId
        """)
    List<WorkspaceOwner> findOwnersOfTeamWorkspaces();

    @FlushesMembershipsAndAccounts
    @Query(value = """
        SELECT EXISTS (
            SELECT FROM membership m JOIN account_view a ON a.account_id = m.account_id
            WHERE m.workspace_id = :workspaceId AND m.account_id = :accountId AND m.left_at IS NULL
              AND m.hidden = false AND a.status IN ('ACTIVE', 'UNCLAIMED'))
        """, nativeQuery = true)
    boolean isActiveVisibleMember(@Param("workspaceId") long workspaceId, @Param("accountId") long accountId);

    /** Whether the account is a current member in any role; a hidden member is one too. */
    @Query(
            value = "SELECT EXISTS (SELECT FROM membership WHERE workspace_id = :workspaceId"
                    + " AND account_id = :accountId AND left_at IS NULL)",
            nativeQuery = true)
    boolean isCurrentMember(@Param("workspaceId") long workspaceId, @Param("accountId") long accountId);

    @Query("SELECT m FROM Membership m WHERE m.workspace.id=:workspaceId AND m.id.accountId IN :accountIds")
    List<Membership> findMembersByAccountIds(
            @Param("workspaceId") long workspaceId, @Param("accountIds") Collection<Long> accountIds);

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.organizations.workspaces.ManagedMembership(
            m.id.accountId, m.role, m.roleSource, m.joinedAt, m.leftAt, m.hidden)
        FROM Membership m WHERE m.workspace.id = :workspaceId ORDER BY m.id.accountId
        """)
    List<ManagedMembership> findManaged(@Param("workspaceId") long workspaceId);

    /** What {@code ServingRequest} reads of a membership, as committed now. */
    record ServingFacts(
            long accountId, boolean now, @Nullable Instant lastLeftAt, boolean hidden) {}

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipRepository$ServingFacts(
            m.id.accountId, CASE WHEN m.leftAt IS NULL THEN true ELSE false END, m.lastLeftAt, m.hidden)
        FROM Membership m WHERE m.workspace.id = :workspaceId AND m.id.accountId IN :accountIds
        """)
    List<ServingFacts> findServingFacts(
            @Param("workspaceId") long workspaceId, @Param("accountIds") Collection<Long> accountIds);

    @Query(
            "SELECT m.id.accountId FROM Membership m WHERE m.workspace.id = :workspaceId AND m.id.accountId IN :accountIds")
    List<Long> findServingAccountIds(
            @Param("workspaceId") long workspaceId, @Param("accountIds") Collection<Long> accountIds);

    /** Share-locks these membership rows, ended ones too. It skips a row that another transaction holds. */
    @Query(value = """
        SELECT account_id FROM membership WHERE workspace_id = :workspaceId AND account_id IN (:accountIds)
        ORDER BY account_id FOR SHARE SKIP LOCKED
        """, nativeQuery = true)
    List<Long> lockForShareOrSkip(
            @Param("workspaceId") long workspaceId, @Param("accountIds") Collection<Long> accountIds);

    /**
     * Ends a standing membership that a restore brought back. The role source is what the live end left, so provider sync
     * adds the person again only when it did then: {@code PERSON} stays out, and so does an owner whom an administrator
     * removed, because an owner's role is always a person's decision.
     *
     * @param source {@code PERSON} or {@code PROVIDER}; an {@code OWNER} keeps {@code PERSON} whatever it names
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        UPDATE membership SET left_at = GREATEST(:at, joined_at), joined_directly = false,
            role_source = CASE WHEN role = 'OWNER' THEN 'PERSON' ELSE :source END
        WHERE workspace_id = :workspaceId AND account_id = :accountId AND left_at IS NULL
        """, nativeQuery = true)
    int endAgain(
            @Param("workspaceId") long workspaceId,
            @Param("accountId") long accountId,
            @Param("source") String source,
            @Param("at") Instant at);

    /** The current membership row, share-locked: a leave waits for the caller's commit. */
    @Query(value = """
        SELECT m.account_id FROM membership m
        WHERE m.workspace_id = :workspaceId AND m.account_id = :accountId AND m.left_at IS NULL
        FOR SHARE
        """, nativeQuery = true)
    List<Long> lockStandingMembership(@Param("workspaceId") long workspaceId, @Param("accountId") long accountId);

    @FlushesMembershipsAndAccounts
    @Query(value = """
        SELECT EXISTS (
            SELECT FROM membership m JOIN account_view a ON a.account_id = m.account_id
            WHERE m.workspace_id = :workspaceId AND m.account_id = :accountId AND m.left_at IS NULL
              AND m.role IN ('ADMIN', 'OWNER') AND a.status = 'ACTIVE')
        """, nativeQuery = true)
    boolean isAdministrator(@Param("workspaceId") long workspaceId, @Param("accountId") long accountId);

    @FlushesMembershipsAndAccounts
    @Query(value = """
        SELECT EXISTS (
            SELECT FROM membership m JOIN account_view a ON a.account_id = m.account_id
            WHERE m.workspace_id = :workspaceId AND m.account_id = :accountId AND m.left_at IS NULL
              AND a.status = 'ACTIVE')
        """, nativeQuery = true)
    boolean isActiveMember(@Param("workspaceId") long workspaceId, @Param("accountId") long accountId);

    @QueryHints({
        @QueryHint(name = HibernateHints.HINT_NATIVE_SPACES, value = "membership"),
        @QueryHint(name = HibernateHints.HINT_NATIVE_SPACES, value = "account"),
        @QueryHint(name = HibernateHints.HINT_NATIVE_SPACES, value = "identity")
    })
    @Query(value = """
        SELECT m.account_id FROM membership m JOIN account_view a ON a.account_id = m.account_id
        WHERE m.workspace_id = :workspaceId AND (:allAccounts OR m.account_id IN (:accountIds))
          AND m.left_at IS NULL AND m.hidden = false
          AND (:anyAiChoice OR NOT a.refuses_ai)
          AND a.status IN ('ACTIVE', 'UNCLAIMED')
          AND (:withoutSources OR EXISTS (
              SELECT FROM person_view p
              WHERE p.account_id = m.account_id AND p.server_id IN (:serverIds) AND p.link_stands))
        """, nativeQuery = true)
    Set<Long> findEligibleAccountIds(
            @Param("workspaceId") long workspaceId,
            @Param("accountIds") Collection<Long> accountIds,
            @Param("allAccounts") boolean allAccounts,
            @Param("anyAiChoice") boolean anyAiChoice,
            @Param("withoutSources") boolean withoutSources,
            @Param("serverIds") Collection<Long> serverIds);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @WorkspaceAgnostic("Account absorption spans workspaces")
    @Query(value = """
        INSERT INTO membership(workspace_id,account_id,role,role_source,hidden,review_selected,onboarding_seen_revision,
            get_started_hidden_at,joined_at,left_at,last_left_at,
            listed_by_connection_ids,joined_directly)
        SELECT workspace_id,:target,role,role_source,hidden,review_selected,onboarding_seen_revision,
            get_started_hidden_at,joined_at,left_at,last_left_at,
            listed_by_connection_ids,joined_directly
        FROM membership WHERE account_id=:source
        ON CONFLICT(workspace_id,account_id) DO UPDATE SET
            role=CASE WHEN membership.role='OWNER' OR EXCLUDED.role='OWNER' THEN 'OWNER'
                WHEN membership.role='ADMIN' OR EXCLUDED.role='ADMIN' THEN 'ADMIN' ELSE 'MEMBER' END,
            role_source=CASE WHEN membership.role='OWNER' OR EXCLUDED.role='OWNER'
                    OR membership.role_source='PERSON' OR EXCLUDED.role_source='PERSON' THEN 'PERSON'
                ELSE 'PROVIDER' END,
            hidden=membership.hidden OR EXCLUDED.hidden,
            review_selected=membership.review_selected OR EXCLUDED.review_selected,
            onboarding_seen_revision=GREATEST(membership.onboarding_seen_revision,EXCLUDED.onboarding_seen_revision),
            get_started_hidden_at=LEAST(membership.get_started_hidden_at,EXCLUDED.get_started_hidden_at),
            joined_at=LEAST(membership.joined_at,EXCLUDED.joined_at),
            left_at=CASE WHEN membership.left_at IS NULL OR EXCLUDED.left_at IS NULL THEN NULL
                ELSE GREATEST(membership.left_at,EXCLUDED.left_at) END,
            last_left_at=GREATEST(membership.last_left_at,EXCLUDED.last_left_at),
            listed_by_connection_ids=ARRAY(SELECT DISTINCT id FROM unnest(
                membership.listed_by_connection_ids || EXCLUDED.listed_by_connection_ids) id ORDER BY id),
            joined_directly=membership.joined_directly OR EXCLUDED.joined_directly
        """, nativeQuery = true)
    int absorbAccount(@Param("target") long target, @Param("source") long source);

    Optional<Membership> findByWorkspace_IdAndId_AccountId(Long workspaceId, Long accountId);

    /** The membership, locked so that an erasure cannot delete it while it changes. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT m FROM Membership m WHERE m.workspace.id = :workspaceId AND m.id.accountId = :accountId")
    Optional<Membership> lockMembership(@Param("workspaceId") long workspaceId, @Param("accountId") long accountId);

    @WorkspaceAgnostic("An account reads its memberships across workspaces")
    List<Membership> findById_AccountId(Long accountId);

    /**
     * Registry discovery returns only tenant IDs, the account's own role and, to an owner, the other owners' account IDs: one row for
     * each other owner, whatever the state of that account, and one row without an owner where there is none. An admin or owner also
     * finds a suspended workspace, because only they can resume it. It lists team workspaces only.
     */
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceListData$Listed(
            m.workspace.id, m.role, other.id.accountId)
        FROM Membership m
        LEFT JOIN Membership other ON other.workspace = m.workspace AND other.id.accountId <> m.id.accountId
          AND other.leftAt IS NULL
          AND other.role = de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole.OWNER
          AND m.role = de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole.OWNER
        WHERE m.id.accountId = :accountId
          AND m.leftAt IS NULL
          AND m.workspace.kind = de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceKind.TEAM
          AND (m.workspace.status = de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace.WorkspaceStatus.ACTIVE
            OR (m.workspace.status = de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace.WorkspaceStatus.SUSPENDED
              AND m.role IN (
                de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole.ADMIN,
                de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole.OWNER)))
        """)
    List<WorkspaceListData.Listed> findListedByAccountId(@Param("accountId") Long accountId);

    /**
     * Hiding again keeps the first time. As {@link #markOnboardingSeen}, it is the last statement of its transaction: a
     * request of the same person that checks the membership meets this lock.
     *
     * @return 0 if the account is no current member
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        UPDATE membership SET get_started_hidden_at = CASE WHEN :hidden THEN COALESCE(get_started_hidden_at, now()) END
        WHERE workspace_id = :workspaceId AND account_id = :accountId AND left_at IS NULL
        """, nativeQuery = true)
    int hideGetStarted(
            @Param("workspaceId") long workspaceId,
            @Param("accountId") long accountId,
            @Param("hidden") boolean hidden);

    /** @return 0 if the account is no current member */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        UPDATE membership SET onboarding_seen_revision = :revision
        WHERE workspace_id = :workspaceId AND account_id = :accountId AND left_at IS NULL
        """, nativeQuery = true)
    int markOnboardingSeen(
            @Param("workspaceId") long workspaceId,
            @Param("accountId") long accountId,
            @Param("revision") long revision);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @WorkspaceAgnostic("Account absorption locks memberships across workspaces")
    @Query("""
        SELECT m FROM Membership m WHERE m.id.accountId IN :accountIds
        ORDER BY m.workspace.id, m.id.accountId
        """)
    List<Membership> lockByAccountIds(@Param("accountIds") Collection<Long> accountIds);

    /** The current members who would leave if this connection gave them no more. */
    @Query(value = """
        SELECT count(*) FROM membership
        WHERE workspace_id = :workspaceId AND left_at IS NULL AND role <> 'OWNER' AND NOT joined_directly
          AND listed_by_connection_ids = ARRAY[CAST(:connectionId AS bigint)]
        """, nativeQuery = true)
    long countHeldOnlyBy(@Param("workspaceId") long workspaceId, @Param("connectionId") long connectionId);

    @Query(value = """
        SELECT EXISTS (SELECT FROM membership
            WHERE workspace_id = :workspaceId AND left_at IS NULL AND :connectionId = ANY(listed_by_connection_ids))
        """, nativeQuery = true)
    boolean existsListedBy(@Param("workspaceId") long workspaceId, @Param("connectionId") long connectionId);

    interface JoiningCount {
        long getListed();

        long getJoining();
    }

    /**
     * How many people these identities are, and how many of them would become members: neither a current member nor one
     * who ended the membership by themselves. An identity that an account disconnected or that was erased joins nobody.
     */
    @QueryHints({
        @QueryHint(name = HibernateHints.HINT_NATIVE_SPACES, value = "membership"),
        @QueryHint(name = HibernateHints.HINT_NATIVE_SPACES, value = "identity")
    })
    @Query(value = """
        SELECT count(*) AS listed, count(*) FILTER (WHERE joins) AS joining
        FROM (
            SELECT bool_and(m.account_id IS NULL OR m.joined_at IS NULL
                    OR (m.left_at IS NOT NULL AND m.role_source <> 'PERSON')) AS joins
            FROM unnest(CAST(:serverIds AS bigint[]), CAST(:subjects AS text[])) listed(server_id, subject)
            LEFT JOIN person_view p ON p.server_id = listed.server_id AND p.provider_team_id = ''
                AND p.provider_user_key = listed.subject
            LEFT JOIN membership m ON m.workspace_id = :workspaceId AND m.account_id = p.account_id
            WHERE p.provider_user_key IS NULL OR p.link_stands
            GROUP BY COALESCE(CAST(p.account_id AS text), listed.server_id || ':' || listed.subject)
        ) person
        """, nativeQuery = true)
    JoiningCount countJoining(
            @Param("workspaceId") long workspaceId,
            @Param("serverIds") Long[] serverIds,
            @Param("subjects") String[] subjects);

    record MemberCount(Long workspaceId, Long members) {}

    /**
     * The members that the member list of each team workspace shows: present, with an account it lists. A workspace
     * without one has no row.
     */
    @WorkspaceAgnostic("An instance admin sees how many members each workspace has, but no count of one to four")
    @QueryHints({
        @QueryHint(name = HibernateHints.HINT_NATIVE_SPACES, value = "membership"),
        @QueryHint(name = HibernateHints.HINT_NATIVE_SPACES, value = "account"),
        @QueryHint(name = HibernateHints.HINT_NATIVE_SPACES, value = "workspace")
    })
    @Query(value = """
        SELECT m.workspace_id, COUNT(*)
        FROM membership m
        JOIN account_view a ON a.account_id = m.account_id
        JOIN workspace w ON w.id = m.workspace_id
        WHERE m.left_at IS NULL AND a.status IN ('ACTIVE', 'UNCLAIMED', 'BLOCKED') AND w.kind = 'TEAM'
        GROUP BY m.workspace_id
        """, nativeQuery = true)
    List<MemberCount> countViewableMembersOfTeamWorkspaces();

    /** What {@link MembershipRequest} reads of a row that this transaction changes with SQL, as committed now. */
    record PlaceFacts(
            Membership.WorkspaceRole role,
            Membership.RoleSource source,
            @Nullable Instant joinedAt,
            @Nullable Instant leftAt) {
        MembershipRequest.Place place() {
            return MembershipRequest.Place.of(role, source, joinedAt, leftAt);
        }
    }

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipRepository$PlaceFacts(
            m.role, m.roleSource, m.joinedAt, m.leftAt)
        FROM Membership m WHERE m.workspace.id = :workspaceId AND m.id.accountId = :accountId
        """)
    Optional<PlaceFacts> findPlaceFacts(@Param("workspaceId") long workspaceId, @Param("accountId") long accountId);

    /**
     * A new membership of an account that joins by its own act through a workspace join link. A membership row that
     * exists stays as it is.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        INSERT INTO membership (workspace_id, account_id, role, role_source, hidden, review_selected,
                                joined_at, joined_directly)
        VALUES (:workspaceId, :accountId, :role, :source, false, false, CURRENT_TIMESTAMP, true)
        ON CONFLICT (workspace_id, account_id) DO NOTHING
        """, nativeQuery = true)
    int insertJoinedByLink(
            @Param("workspaceId") long workspaceId,
            @Param("accountId") long accountId,
            @Param("role") String role,
            @Param("source") String source);

    /** An ended membership that comes back by the account's own act. A current one stays as it is. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        UPDATE membership SET left_at = NULL, role = :role, role_source = :source, joined_directly = true,
            joined_at = COALESCE(joined_at, CURRENT_TIMESTAMP)
        WHERE workspace_id = :workspaceId AND account_id = :accountId AND left_at IS NOT NULL
        """, nativeQuery = true)
    int rejoinByLink(
            @Param("workspaceId") long workspaceId,
            @Param("accountId") long accountId,
            @Param("role") String role,
            @Param("source") String source);

    /** The invitation now holds a membership that a connection made, so it stays when that connection gives it no more. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        UPDATE membership SET joined_directly = true
        WHERE workspace_id = :workspaceId AND account_id = :accountId AND left_at IS NULL AND NOT joined_directly
        """, nativeQuery = true)
    int holdByLink(@Param("workspaceId") long workspaceId, @Param("accountId") long accountId);

    /**
     * Does not replace an existing membership or its role under concurrent insertion. The row of a hidden contributor
     * who never was a member becomes the membership and keeps {@code hidden}. A {@code DO UPDATE} would lock the row of
     * each member whom a sync lists.
     */
    @Modifying
    @Transactional
    @Query(value = """
        WITH contributor_joins AS (
            UPDATE membership SET role = :role, joined_at = CURRENT_TIMESTAMP, left_at = NULL,
                joined_directly = :joinedDirectly
            WHERE workspace_id = :workspaceId AND account_id = :accountId AND joined_at IS NULL)
        INSERT INTO membership (workspace_id, account_id, role, hidden, review_selected, joined_at,
                                joined_directly)
        VALUES (:workspaceId, :accountId, :role, :hidden, false, CURRENT_TIMESTAMP, :joinedDirectly)
        ON CONFLICT (workspace_id, account_id) DO NOTHING
        """, nativeQuery = true)
    int insertIfAbsent(
            @Param("workspaceId") Long workspaceId,
            @Param("accountId") Long accountId,
            @Param("role") String role,
            @Param("hidden") boolean hidden,
            @Param("joinedDirectly") boolean joinedDirectly);

    @Modifying
    @Transactional
    @Query("DELETE FROM Membership wm WHERE wm.workspace.id = :workspaceId")
    void deleteAllByWorkspaceId(@Param("workspaceId") Long workspaceId);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @WorkspaceAgnostic("Account erasure or verified absorption removes memberships across workspaces")
    @Query("DELETE FROM Membership m WHERE m.id.accountId = :accountId")
    void deleteByAccountId(@Param("accountId") long accountId);
}
