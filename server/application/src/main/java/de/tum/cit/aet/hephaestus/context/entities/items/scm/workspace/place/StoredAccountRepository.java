package de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.place;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

/** The accounts of the source-control tools. They stand in one table for every tool. */
@Transactional(readOnly = true)
interface StoredAccountRepository extends Repository<ProviderUser, Long> {
    /** These stored accounts. An account whose person was erased is left out. */
    @Query(value = "SELECT" + StoredAccount.COLUMNS + """
        FROM public.provider_user u WHERE u.id = ANY(CAST(:users AS bigint[])) AND u.type IN ('USER', 'BOT')
          AND u.login IS NOT NULL AND NOT public.person_identity_erased(u.server_id, u.provider_user_key, '')
        """, nativeQuery = true)
    List<StoredAccount> accounts(long workspaceId, Long[] users);

    interface Peer {
        long getAccountId();

        @Nullable
        Long getUserId();
    }

    /** The current members who linked one of these stored accounts, with every stored account that they linked. */
    @Query(value = """
        SELECT DISTINCT m.account_id AS accountId, peer.id AS userId FROM public.provider_user u
        JOIN public.standing_link_view i ON i.server_id = u.server_id AND i.provider_team_id = ''
            AND i.provider_user_key = u.provider_user_key AND i.provider_team_id = u.provider_team_id
        JOIN public.member_view m ON m.account_id = i.account_id AND m.workspace_id = :workspaceId AND m.is_current
        LEFT JOIN public.standing_link_view other ON other.account_id = m.account_id AND other.provider_team_id = ''
        LEFT JOIN public.provider_user peer ON peer.server_id = other.server_id AND peer.type = 'USER'
            AND peer.provider_user_key = other.provider_user_key AND peer.provider_team_id = other.provider_team_id
        WHERE u.id = ANY(CAST(:users AS bigint[])) AND u.type = 'USER'
        """, nativeQuery = true)
    List<Peer> peers(long workspaceId, Long[] users);

    /** The stored accounts that these current members linked. */
    @Query(value = """
        SELECT u.id FROM public.provider_user u
        JOIN public.standing_link_view i ON i.server_id = u.server_id AND i.provider_team_id = ''
            AND i.provider_user_key = u.provider_user_key AND i.provider_team_id = u.provider_team_id
        JOIN public.member_view m ON m.account_id = i.account_id AND m.workspace_id = :workspaceId AND m.is_current
        WHERE m.account_id = ANY(CAST(:accountIds AS bigint[]))
        """, nativeQuery = true)
    Set<Long> linked(long workspaceId, Long[] accountIds);
}
