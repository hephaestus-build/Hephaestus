package de.tum.cit.aet.hephaestus.work.scm.workspace.place;

import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import java.util.List;
import java.util.Set;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** The accounts of the source-control tools. They stand in one table for every tool. */
interface StoredAccountRepository extends Repository<User, Long> {
    /** These stored accounts. An account whose person was erased is left out. */
    @Query(value = "SELECT" + StoredAccount.COLUMNS + """
        FROM public."user" u WHERE u.id = ANY(CAST(:users AS bigint[])) AND u.type IN ('USER', 'BOT')
          AND u.login IS NOT NULL AND NOT public.person_identity_erased(u.provider_id, CAST(u.native_id AS text), '')
        """, nativeQuery = true)
    List<StoredAccount> accounts(long workspaceId, Long[] users);

    /** The stored accounts that these current members linked. */
    @Query(value = """
        SELECT u.id FROM public."user" u
        JOIN public.standing_link_view i ON i.provider_id = u.provider_id AND i.provider_team_id = ''
            AND i.provider_user_key = CAST(u.native_id AS text)
        JOIN public.member_view m ON m.account_id = i.account_id AND m.workspace_id = :workspaceId AND m.is_current
        WHERE m.account_id = ANY(CAST(:accountIds AS bigint[]))
        """, nativeQuery = true)
    Set<Long> linked(long workspaceId, Long[] accountIds);
}
