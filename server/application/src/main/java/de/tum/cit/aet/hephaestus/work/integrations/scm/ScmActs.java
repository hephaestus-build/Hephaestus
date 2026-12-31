package de.tum.cit.aet.hephaestus.work.integrations.scm;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Origin;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ReadableItems;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmReferences;
import de.tum.cit.aet.hephaestus.work.scm.workspace.place.ScmPlaces;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.work.spi.WorkActivityReader.Event;
import de.tum.cit.aet.hephaestus.work.spi.WorkActivityReader.Found;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.hibernate.Session;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Turns the acts that one tool reads from its own tables into events. The reader's access is part of the statement, so
 * an act on work that they may not open is never read. This class names no table of a tool.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ScmActs {
    private final EntityManager entityManager;
    private final RepositoryReadAccess access;
    private final ScmPlaces accounts;
    private final ScmReferences references;

    private record Act(
            long item,
            String kind,
            long source,
            long parent,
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
        var statement = entityManager
                .unwrap(Session.class)
                .createNativeQuery("""
                    WITH readable AS MATERIALIZED (
                        SELECT item_id,kind,source_id,parent_id,files FROM\s""" + ReadableItems.FROM + """
                         WHERE readable_item.source_tool=:tool
                    ), act AS (""" + acts + """
                    ), latest AS MATERIALIZED (
                        SELECT item_id,kind,person,max(at) AS at FROM act WHERE at>=:from AND at<:to
                        GROUP BY item_id,kind,person,date_trunc('day',at AT TIME ZONE 'UTC')
                    ), place(parent_id,connection_id) AS MATERIALIZED (
                        SELECT p.parent_id,(SELECT s.connection_id FROM item_source s WHERE s.item_id=p.parent_id)
                        FROM (SELECT DISTINCT r.parent_id FROM latest l JOIN readable r ON r.item_id=l.item_id) p
                    )
                    SELECT r.item_id,r.kind AS item_kind,r.source_id,r.parent_id,own.connection_id,l.kind AS act,l.person,l.at
                    FROM latest l JOIN readable r ON r.item_id=l.item_id
                    JOIN place own ON own.parent_id=r.parent_id AND own.connection_id IS NOT NULL
                    """, Object[].class)
                .setParameter("tool", tool.name())
                .setParameter("from", from)
                .setParameter("to", to);
        ReadableItems.Grants.of(features).bind(statement, workspaceId);
        var found = new ArrayList<Act>();
        var users = new HashMap<Long, Set<Long>>();
        for (var row : statement.getResultList()) {
            var person = row[6] == null ? null : number(row[6]);
            var act = new Act(
                    number(row[0]),
                    (String) row[1],
                    number(row[2]),
                    number(row[3]),
                    number(row[4]),
                    (String) row[5],
                    person,
                    (Instant) row[7]);
            found.add(act);
            var named = users.computeIfAbsent(act.connection(), ignored -> new HashSet<>());
            if (person != null) named.add(person);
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
                    new ItemRef(
                            workspaceId,
                            act.item(),
                            new ItemKind(act.kind()),
                            act.source(),
                            act.parent(),
                            act.connection(),
                            tool.name()),
                    Objects.requireNonNull(origins.get(act.connection())),
                    actor,
                    act.act(),
                    act.at()));
        }
        return new Found(events, Set.of());
    }

    private static long number(Object value) {
        return ((Number) value).longValue();
    }
}
