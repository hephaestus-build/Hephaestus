package de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.place;

import org.jspecify.annotations.Nullable;

/** One stored account of a source-control tool, as a query of any tool selects it with {@link #COLUMNS}. */
public interface StoredAccount {
    /**
     * The columns of the row {@code u} of {@code public.provider_user}, for a query with a {@code workspaceId}. The Hephaestus
     * account that linked it is there also for a person who left or is being removed: the caller withholds by it.
     */
    String COLUMNS = """
             u.id AS userId, u.server_id AS serverId, u.login AS login, u.name AS name,
            u.avatar_url AS avatarUrl, u.html_url AS htmlUrl,
            (u.type = 'BOT' OR EXISTS (SELECT 1 FROM public.activity_automation machine
                WHERE machine.workspace_id = :workspaceId AND machine.user_id = u.id)) AS automated,
            (SELECT i.account_id FROM public.standing_link_view i WHERE i.server_id = u.server_id AND i.provider_team_id = ''
                AND i.provider_user_key = u.provider_user_key AND i.provider_team_id = u.provider_team_id) AS accountId
        """;

    /** The accounts that one current member of the workspace linked, as {@code reader (id)}. */
    String READER = """
        reader (id) AS (
            SELECT u.id FROM public.standing_link_view link
            JOIN public.member_view m ON m.account_id = link.account_id AND m.workspace_id = :workspaceId AND m.is_current
            JOIN public.provider_user u ON u.server_id = link.server_id AND u.type = 'USER'
                AND u.provider_user_key = link.provider_user_key AND u.provider_team_id = link.provider_team_id
            WHERE link.provider_team_id = '' AND link.account_id = :accountId
        )
        """;

    long getUserId();

    long getServerId();

    String getLogin();

    @Nullable
    String getName();

    @Nullable
    String getAvatarUrl();

    @Nullable
    String getHtmlUrl();

    boolean getAutomated();

    @Nullable
    Long getAccountId();
}
