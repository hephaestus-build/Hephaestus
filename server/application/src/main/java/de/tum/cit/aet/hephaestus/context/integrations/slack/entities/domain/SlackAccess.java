package de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain;

import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads.ItemAccess;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
@Transactional(readOnly = true)
public class SlackAccess {
    private final OwnerScope owners;
    private final JdbcClient jdbc;

    public record Scope(AccessRule.Reader reader, AccessRule.Request request) implements AccessRule.AccessParameters {
        @Override
        public long workspaceId() {
            return reader.workspaceId();
        }

        @Override
        public long connectionId() {
            return reader.connectionId();
        }
    }

    public record Selection(
            long item,
            long server,
            String team,
            String channel,
            String root,
            String latest,
            boolean teamWide,
            boolean complete) {}

    private static final String THREADS = """
        SELECT t.item_id, k.server_id, t.slack_team_id, t.slack_channel_id, t.slack_thread_ts, t.last_ts,
               c.is_public, (c.members_complete AND c.team_members_complete)
        FROM slack.thread t
        JOIN item_connection i ON i.workspace_id=t.workspace_id AND i.connection_id=t.connection_id AND i.item_id=t.item_id
        JOIN active_connection k ON k.workspace_id=i.workspace_id AND k.connection_id=i.connection_id AND k.server_id=i.server_id
             AND k.kind='SLACK' AND k.provider_team_id=t.slack_team_id
        JOIN slack.channel c ON c.workspace_id=t.workspace_id AND c.connection_id=t.connection_id
             AND c.server_id=k.server_id AND c.slack_team_id=t.slack_team_id AND c.slack_channel_id=t.slack_channel_id
        WHERE t.workspace_id=:workspaceId AND t.connection_id=:connectionId AND t.last_ts IS NOT NULL
          AND c.consent_state='ACTIVE' AND c.archived_at IS NULL AND c.readers_notice_at IS NOT NULL
          AND (:system OR EXISTS (
             SELECT 1 FROM slack.team_member tm
             WHERE tm.workspace_id=t.workspace_id AND tm.connection_id=t.connection_id AND tm.slack_team_id=t.slack_team_id
               AND c.team_members_complete AND tm.slack_user_id IN (:subjects)
               AND ((c.is_public AND NOT tm.guest) OR (c.members_complete AND EXISTS (
                 SELECT 1 FROM slack.channel_member cm
                 WHERE cm.workspace_id=tm.workspace_id AND cm.connection_id=tm.connection_id
                   AND cm.slack_team_id=tm.slack_team_id AND cm.slack_user_id=tm.slack_user_id
                   AND cm.slack_channel_id=c.slack_channel_id)))))
        """;

    private static final String TURNS = """
            FROM slack.message m
            WHERE m.workspace_id=t.workspace_id AND m.connection_id=t.connection_id
              AND m.slack_team_id=t.slack_team_id AND m.slack_channel_id=t.slack_channel_id
              AND coalesce(m.slack_thread_ts,m.slack_ts)=t.slack_thread_ts AND m.deleted_at IS NULL
            """;

    // Match the projector. A withheld or erased turn breaks the thread. At least one turn must be readable.
    private static final String READABLE = " AND NOT EXISTS (SELECT 1 " + TURNS
            + " AND NOT (true " + SlackMessageRepository.VISIBLE_ON_CHANNEL + "))"
            + " AND EXISTS (SELECT 1 " + TURNS + " AND NOT " + SlackMessageRepository.AUTHOR_CHOSE_NO_AI
            + " AND (:filter='' OR public.item_words(m.text) @@ plainto_tsquery('simple',:filter))) ";

    public List<Selection> list(ItemAccess<Scope> access, long item, int offset, int limit) {
        return find(access, item, "", offset, limit);
    }

    public List<Selection> find(ItemAccess<Scope> access, long item, String filter, int offset, int limit) {
        return permitted(access, item, filter, false)
                .map(statement -> rows(statement.param("offset", offset).param("limit", limit)))
                .orElseGet(List::of);
    }

    public long count(ItemAccess<Scope> access) {
        return permitted(access, 0, "", true)
                .map(statement -> statement.query(Long.class).single())
                .orElse(0L);
    }

    private Optional<JdbcClient.StatementSpec> permitted(
            ItemAccess<Scope> access, long item, String filter, boolean count) {
        var scope = access.parameters();
        var reader = scope.reader();
        boolean system = reader.accountId() == 0
                && Set.of("SHARED", "WORK", "REVIEW").contains(scope.request().purpose());
        if ((!system && reader.subjects().isEmpty())
                || access.permitted().filter(Set::isEmpty).isPresent()) return Optional.empty();
        var sql = THREADS + """
                AND k.lifecycle_generation=:life AND k.credentials_generation=:credential
                AND (:item=0 OR t.item_id=:item)
                """
                // Read the matching IDs once, before PostgreSQL checks membership for each candidate.
                + (filter.isEmpty()
                        ? ""
                        : " AND t.item_id=ANY(ARRAY(SELECT * FROM public.matching_items(:workspaceId,:connectionId,:filter))) ")
                + READABLE
                + (access.permitted().isPresent() ? " AND CAST(t.item_id AS text) IN (:permitted)" : "");
        var statement = base(
                        scope.workspaceId(),
                        scope.connectionId(),
                        system,
                        reader.subjects(),
                        count
                                ? "SELECT count(*) FROM (" + sql + ") permitted"
                                : sql + " ORDER BY t.last_ts DESC,t.item_id DESC LIMIT :limit OFFSET :offset")
                .param("life", reader.version().lifecycle())
                .param("credential", reader.version().credential())
                .param("item", item)
                .param("filter", filter);
        access.permitted().ifPresent(ids -> statement.param("permitted", ids));
        return Optional.of(statement);
    }

    public Optional<Long> linkedItem(long workspace, long connection, String channel, String stamp) {
        owners.ofWorkspaceJob(workspace);
        return jdbc.sql("""
         SELECT t.item_id FROM slack.thread t JOIN slack.message m ON m.workspace_id=t.workspace_id
          AND m.connection_id=t.connection_id AND m.slack_team_id=t.slack_team_id AND m.slack_channel_id=t.slack_channel_id
          AND coalesce(m.slack_thread_ts,m.slack_ts)=t.slack_thread_ts
         WHERE t.workspace_id=:workspaceId AND t.connection_id=:connectionId AND t.slack_channel_id=:channel
          AND m.slack_ts=:stamp AND m.deleted_at IS NULL
         """)
                .param("workspaceId", workspace)
                .param("connectionId", connection)
                .param("channel", channel)
                .param("stamp", stamp)
                .query(Long.class)
                .optional();
    }

    public boolean stored(
            Principal principal, Selection row, String stamp, String author, String text, @Nullable Instant edit) {
        owners.ofWorkspaceJob(principal.workspace());
        return jdbc.sql("""
          SELECT EXISTS(SELECT 1 FROM slack.message m JOIN slack.channel c
           ON c.workspace_id=m.workspace_id AND c.slack_channel_id=m.slack_channel_id
           WHERE m.workspace_id=:workspaceId AND m.connection_id=:connectionId AND m.slack_channel_id=:channel
             AND m.slack_ts=:stamp AND coalesce(m.slack_thread_ts,m.slack_ts)=:root
             AND m.author_slack_user_id=:author AND m.text=:body
             AND m.edited_at IS NOT DISTINCT FROM CAST(:edit AS timestamptz)
          """ + SlackMessageRepository.MESSAGE_READ_GUARD + ")")
                .param("workspaceId", principal.workspace())
                .param("connectionId", principal.connection())
                .param("activeTeamId", principal.team())
                .param("channel", row.channel())
                .param("root", row.root())
                .param("stamp", stamp)
                .param("author", author)
                .param("body", text)
                .param("edit", edit == null ? null : Timestamp.from(edit))
                .query(Boolean.class)
                .single();
    }

    public Optional<Selection> addressed(Principal principal, long item, String channel, String root) {
        if (!"slack".equals(principal.integration()) || (item == 0 && (channel.isBlank() || root.isBlank())))
            return Optional.empty();
        var rows = rows(base(principal.workspace(), principal.connection(), true, Set.of(), THREADS + """
            AND k.server_id=:server AND t.slack_team_id=:team
            AND (:item=0 OR t.item_id=:item) AND (:channel='' OR t.slack_channel_id=:channel)
            AND (:root='' OR t.slack_thread_ts=:root)
            """)
                .param("server", principal.server())
                .param("team", principal.team())
                .param("item", item)
                .param("channel", channel)
                .param("root", root));
        return rows.size() == 1 ? Optional.of(rows.getFirst()) : Optional.empty();
    }

    /** A thread of the channel that holds this item's thread. An answer can go to another thread there. */
    public Optional<Selection> inChannel(Principal principal, long item, String root) {
        return addressed(principal, item, "", "")
                .flatMap(own ->
                        own.root().equals(root) ? Optional.of(own) : addressed(principal, 0, own.channel(), root));
    }

    /** The newest threads of the channel that the shared session of this item can read. */
    public List<Selection> channel(ItemAccess<Scope> access, String channel, int limit) {
        var scope = access.parameters();
        return rows(base(
                        scope.workspaceId(),
                        scope.connectionId(),
                        true,
                        Set.of(),
                        THREADS + """
            AND k.lifecycle_generation=:life AND k.credentials_generation=:credential
            AND t.slack_channel_id=:channel
            """ + READABLE + " ORDER BY t.last_ts DESC,t.item_id DESC LIMIT :limit")
                .param("life", scope.reader().version().lifecycle())
                .param("credential", scope.reader().version().credential())
                .param("channel", channel)
                .param("filter", "")
                .param("limit", limit));
    }

    /**
     * What Hephaestus wrote in a channel.
     *
     * @param item the thread whose question it answers, also when it stands outside that thread
     */
    public record Own(long item, String ts, String root, boolean top, String text) {
        @Override
        public String toString() {
            return "Own[redacted]";
        }
    }

    /** The newest messages of Hephaestus that answer a question in one of these threads. */
    public List<Own> own(long workspace, long connection, Set<Long> items, int limit) {
        owners.ofWorkspaceJob(workspace);
        return jdbc.sql("""
            SELECT t.item_id, o.ts, o.root, o.top, o.text
            FROM slack.thread t CROSS JOIN jsonb_to_recordset(t.own_messages)
                 AS o(ts text, root text, top boolean, text text)
            WHERE t.workspace_id=:workspaceId AND t.connection_id=:connectionId AND t.item_id IN (:items)
            ORDER BY o.ts DESC LIMIT :limit
            """)
                .param("workspaceId", workspace)
                .param("connectionId", connection)
                .param("items", items)
                .param("limit", limit)
                .query((rs, index) ->
                        new Own(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getBoolean(4), rs.getString(5)))
                .list();
    }

    private JdbcClient.StatementSpec base(
            long workspace, long connection, boolean system, Set<String> subjects, String sql) {
        owners.ofWorkspaceJob(workspace);
        return jdbc.sql(sql)
                .param("workspaceId", workspace)
                .param("connectionId", connection)
                .param("system", system)
                .param("subjects", subjects.isEmpty() ? Set.of("") : subjects);
    }

    private static List<Selection> rows(JdbcClient.StatementSpec statement) {
        return statement
                .query((rs, index) -> new Selection(
                        rs.getLong(1),
                        rs.getLong(2),
                        rs.getString(3),
                        rs.getString(4),
                        rs.getString(5),
                        rs.getString(6),
                        rs.getBoolean(7),
                        rs.getBoolean(8)))
                .list();
    }

    public record Audience(String version, Optional<Set<Long>> accounts) {}

    public Audience audience(long workspace, long connection, Selection thread, String bot) {
        owners.ofWorkspaceJob(workspace);
        var digest = new CanonicalDigest()
                .add(thread.team())
                .add(thread.channel())
                .add(Boolean.toString(thread.teamWide()))
                .add(Boolean.toString(thread.complete()));
        var ids = new HashSet<Long>();
        var members = jdbc.sql("""
             SELECT cm.slack_user_id, p.account_id
             FROM slack.channel_member cm
             LEFT JOIN slack.team_member tm ON tm.workspace_id=cm.workspace_id AND tm.connection_id=cm.connection_id
                 AND tm.slack_team_id=cm.slack_team_id AND tm.slack_user_id=cm.slack_user_id AND NOT tm.guest
             LEFT JOIN person_view p ON p.server_id=:server
                 AND p.provider_team_id=tm.slack_team_id AND p.provider_user_key=tm.slack_user_id AND p.link_stands
             WHERE cm.workspace_id=:workspaceId AND cm.connection_id=:connectionId AND cm.slack_team_id=:team
                 AND cm.slack_channel_id=:channel AND cm.slack_user_id<>:bot
             ORDER BY cm.slack_user_id,p.account_id
             """)
                .param("server", thread.server())
                .param("workspaceId", workspace)
                .param("connectionId", connection)
                .param("team", thread.team())
                .param("channel", thread.channel())
                .param("bot", bot)
                .query((rs, index) -> {
                    digest.add(rs.getString(1)).add(Long.toString(rs.getLong(2)));
                    return rs.getLong(2);
                })
                .list();
        ids.addAll(members);
        return new Audience(
                digest.hex(),
                thread.complete() && !thread.teamWide() && !ids.contains(0L) && !ids.isEmpty()
                        ? Optional.of(Set.copyOf(ids))
                        : Optional.empty());
    }
}
