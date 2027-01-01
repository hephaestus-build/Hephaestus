package de.tum.cit.aet.hephaestus.context.queries.activity.overview;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference.Origin;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ReadableItems;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmReferences;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.place.ScmPlaces;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkActivityReader.Event;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkActivityReader.Found;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Turns the acts that one tool reads from its own tables into events. The reader's access is part of the statement, so
 * an act on work that they may not open is never read. This class names no table of a tool.
 */
@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
public class RepositoryActivity {
    private final JdbcClient jdbc;
    private final RepositoryReadAccess access;
    private final ScmPlaces accounts;
    private final ScmReferences references;

    private record Act(
            long item,
            String kind,
            long connection,
            String act,
            @Nullable Long person,
            Instant at) {}

    /**
     * @param acts a query over {@code readable}, the items that the reader may open, each with {@code files}: whether they may
     *     read its files too. It has one row for each act: item_id,
     *     kind, person and at. A null person means that the tool did not say who did it
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Found read(IntegrationKind tool, String acts, long workspaceId, long accountId, Instant from, Instant to) {
        var features = access.features(workspaceId, accountId);
        if (features.isEmpty()) return Found.NOTHING;
        var statement = jdbc.sql("""
                    WITH readable AS MATERIALIZED (
                        SELECT item_id,kind,work_id,repository_item_id,connection_id,files FROM\s""" + ReadableItems.FROM + """
                         WHERE readable_item.source_tool=:tool
                    ), act AS (""" + acts + """
                    ), latest AS MATERIALIZED (
                        SELECT item_id,kind,person,max(at) AS at FROM act WHERE at>=:from AND at<:to
                        GROUP BY item_id,kind,person,date_trunc('day',at AT TIME ZONE 'UTC')
                    )
                    SELECT r.item_id,r.kind AS item_kind,r.work_id,r.repository_item_id,r.connection_id,l.kind AS act,l.person,l.at
                    FROM latest l JOIN readable r ON r.item_id=l.item_id
                    """)
                .param("tool", tool.name())
                .param("workspaceId", workspaceId)
                .param("from", Timestamp.from(from))
                .param("to", Timestamp.from(to));
        ReadableItems.Grants.of(features)
                .numbers()
                .forEach((name, values) -> statement.param(name, new SqlArrayValue("bigint", (Object[]) values)));
        var found = statement
                .query((row, number) -> new Act(
                        row.getLong("item_id"),
                        row.getString("item_kind"),
                        row.getLong("connection_id"),
                        row.getString("act"),
                        row.getObject("person", Long.class),
                        row.getTimestamp("at").toInstant()))
                .list();
        var users = new HashMap<Long, Set<Long>>();
        for (var act : found) {
            var named = users.computeIfAbsent(act.connection(), ignored -> new HashSet<>());
            if (act.person() != null) named.add(act.person());
        }
        if (found.isEmpty()) return Found.NOTHING;
        var people = accounts.accounts(workspaceId, accountId, users);
        var page = references.page(workspaceId);
        var origins = new HashMap<Long, Origin>();
        for (var connection : users.keySet())
            page.onConnection(connection).sources().values().stream()
                    .findFirst()
                    .ifPresent(source -> origins.put(connection, source.origin()));
        var events = new ArrayList<Event>();
        for (var act : found) {
            var actor = act.person() == null
                    ? null
                    : people.getOrDefault(act.connection(), Map.of()).get(act.person());
            // A hidden person is absent, except for themselves. An event without a name would still show what they did.
            if (act.person() != null && actor == null) continue;
            events.add(new Event(
                    new ItemRef(workspaceId, act.item(), new ItemKind(act.kind()), act.connection()),
                    Objects.requireNonNull(origins.get(act.connection())),
                    actor,
                    act.act(),
                    act.at()));
        }
        return new Found(events, Set.of());
    }
}
