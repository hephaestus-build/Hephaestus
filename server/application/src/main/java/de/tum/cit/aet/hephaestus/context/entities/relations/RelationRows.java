package de.tum.cit.aet.hephaestus.context.entities.relations;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.Destination;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Follow;
import de.tum.cit.aet.hephaestus.context.entities.relations.ItemRelations.Inventory;
import de.tum.cit.aet.hephaestus.context.entities.relations.ItemRelations.Target;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@RequiredArgsConstructor
public class RelationRows {
    private final JdbcClient jdbc;

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean replace(long workspaceId, long connectionId, Address source, String relation, List<Target> targets) {
        long item = Long.parseLong(source.item());
        if (relation.equals("parent")) {
            if (targets.size() > 1
                    || !Set.of("description", "body").contains(source.part())
                    || source.member().isPresent()) throw new IllegalArgumentException("Expected one issue parent");
            if (!targets.isEmpty()) {
                long parent = Long.parseLong(targets.getFirst().address().item());
                if (wouldCycle(workspaceId, connectionId, item, parent)) return false;
            }
        }
        // Lock even for the first observation, when there are no edges to lock.
        jdbc.sql("""
                SELECT c.item_id FROM item_connection c JOIN item i ON i.workspace_id=c.workspace_id AND i.id=c.item_id
                WHERE c.workspace_id=? AND c.connection_id=? AND c.item_id=? AND i.kind=? AND i.removed_at IS NULL
                FOR NO KEY UPDATE OF c
                """)
                .params(workspaceId, connectionId, item, source.kind())
                .query(Long.class)
                .single();
        var previous = jdbc.sql("""
                DELETE FROM item_relation WHERE workspace_id=? AND connection_id=? AND from_item_id=? AND kind=?
                    AND from_part=? AND from_member IS NOT DISTINCT FROM CAST(? AS text)
                RETURNING coalesce(to_item_id,0)
                """)
                .params(workspaceId, connectionId, item, relation, source.part())
                .param(source.member().orElse(null))
                .query(Long.class)
                .set();
        if (targets.isEmpty()) return !previous.isEmpty();
        var ids = targets.stream().map(t -> Long.valueOf(t.address().item())).toList();
        int written = jdbc.sql("""
                INSERT INTO item_relation(workspace_id,connection_id,from_item_id,kind,from_part,from_member,version,
                                          from_place,to_item_id,to_part,to_member,to_place,to_version)
                SELECT i.workspace_id,?,?,?,?,?,?,t.source_place,i.id,t.part,t.member,t.place,t.version
                FROM unnest(?,?,?,?,?,?,?) AS t(item_id,kind,part,member,place,version,source_place)
                JOIN item i ON i.workspace_id=? AND i.id=t.item_id AND i.kind=t.kind AND i.removed_at IS NULL
                WHERE ?='mentions' OR EXISTS (
                    SELECT FROM item_connection c WHERE c.workspace_id=i.workspace_id AND c.item_id=i.id
                        AND c.connection_id=?)
                """)
                .params(connectionId, item, relation, source.part())
                .param(source.member().orElse(null))
                .params(
                        source.version().orElseThrow(),
                        new SqlArrayValue("bigint", ids.toArray()),
                        text(targets, t -> t.address().kind()),
                        text(targets, t -> t.address().part()),
                        text(targets, t -> t.address().member().orElse(null)),
                        text(targets, t -> t.place().orElse(null)),
                        text(targets, t -> t.address().version().orElse(null)),
                        text(targets, Target::sourcePlace),
                        workspaceId,
                        relation,
                        connectionId)
                .update();
        if (written != targets.size()) throw new IllegalStateException("Relation target changed");
        return !previous.equals(Set.copyOf(ids));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public int issues(
            long workspace,
            long connection,
            Address issue,
            Inventory side,
            List<Address> peers,
            @Nullable Boolean add) {
        long root = Long.parseLong(issue.item());
        String end = switch (side) {
            case BLOCKED_BY -> "to_item_id=:root";
            case BLOCKING -> "from_item_id=:root";
            case RELATED -> "(from_item_id=:root OR to_item_id=:root)";
        };
        // One complete list and a notification can describe the same edge from opposite ends.
        jdbc.sql("SELECT count(pg_advisory_xact_lock(hashtextextended('issue-links:' || CAST(? AS text), ?)))")
                .params(workspace, connection)
                .query(Long.class)
                .single();
        var previous = jdbc.sql(
                        """
                DELETE FROM item_relation WHERE workspace_id=:workspace AND connection_id=:connection
                    AND kind=:kind AND (CAST(:only AS bigint) IS NULL OR from_item_id=:only) AND\s""" + end + " RETURNING CASE WHEN from_item_id=:root THEN to_item_id ELSE from_item_id END")
                .param("workspace", workspace)
                .param("connection", connection)
                .param("kind", side.relation)
                .param("root", root)
                .param(
                        "only",
                        add == null ? null : Long.valueOf(peers.getFirst().item()))
                .query(Long.class)
                .set();
        if (Boolean.FALSE.equals(add)) return previous.size();
        var next = new HashSet<Long>();
        for (var peer : peers) {
            long id = Long.parseLong(peer.item());
            if (id == root || !next.add(id)) continue;
            boolean inverse = side == Inventory.BLOCKED_BY || (side == Inventory.RELATED && id < root);
            var source = inverse ? peer : issue;
            int written = jdbc.sql("""
                    INSERT INTO item_relation(workspace_id,connection_id,from_item_id,kind,to_item_id,from_part,
                        from_place,version,to_part)
                    SELECT a.workspace_id,a.connection_id,a.item_id,?,b.item_id,'description',?,?,'description'
                    FROM item_connection a JOIN item_connection b ON b.workspace_id=a.workspace_id
                        AND b.connection_id=a.connection_id AND b.server_id=a.server_id
                    WHERE a.workspace_id=? AND a.connection_id=? AND a.item_id=? AND b.item_id=?
                    """)
                    .params(
                            side.relation,
                            side.relation,
                            source.version().orElseThrow(),
                            workspace,
                            connection,
                            inverse ? id : root,
                            inverse ? root : id)
                    .update();
            if (written != 1) throw new IllegalStateException("Issue is no longer imported");
        }
        return previous.size()
                + next.size()
                - 2 * (int) next.stream().filter(previous::contains).count();
    }

    private boolean wouldCycle(long workspace, long connection, long child, long parent) {
        // Concurrent moves of different children can together form a cycle. Check after both use the same lock.
        jdbc.sql("SELECT count(pg_advisory_xact_lock(hashtextextended('issue-parent:' || CAST(? AS text), ?)))")
                .params(workspace, connection)
                .query(Long.class)
                .single();
        return jdbc.sql("""
                WITH RECURSIVE ancestors(id) AS (
                    SELECT CAST(? AS bigint)
                    UNION
                    SELECT r.to_item_id FROM item_relation r JOIN ancestors a ON a.id=r.from_item_id
                    WHERE r.workspace_id=? AND r.connection_id=? AND r.kind='parent'
                )
                SELECT EXISTS(SELECT 1 FROM ancestors WHERE id=?)
                """)
                .params(parent, workspace, connection, child)
                .query(Boolean.class)
                .single();
    }

    /** A source and its target can be imported in concurrent transactions, in either order. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockLinks(long workspace) {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended('item links',?))")
                .param(workspace)
                .query((row, index) -> true)
                .single();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean identify(long workspace, long connection, long item, List<String> keys) {
        return jdbc.sql("""
            UPDATE item_connection SET link_keys=? WHERE workspace_id=? AND connection_id=? AND item_id=?
            AND link_keys IS DISTINCT FROM ?
            """)
                        .param(new SqlArrayValue("text", keys.toArray()))
                        .params(workspace, connection, item)
                        .param(new SqlArrayValue("text", keys.toArray()))
                        .update()
                > 0;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Long> lookup(long workspace, String key) {
        return jdbc.sql("""
            SELECT min(item_id) FROM item_connection WHERE workspace_id=? AND link_keys @> ARRAY[CAST(? AS text)]
            HAVING count(DISTINCT item_id)=1
            """).params(workspace, key).query(Long.class).optional();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void clear(long workspace, long connection, long item, String part) {
        jdbc.sql("""
            DELETE FROM item_relation WHERE workspace_id=? AND connection_id=? AND from_item_id=?
                AND from_part=? AND kind='mentions'
            """).params(workspace, connection, item, part).update();
    }

    public record Pending(Destination target, String sourcePlace) {}

    @Transactional(propagation = Propagation.MANDATORY)
    public void pending(long workspace, long connection, Address source, Pending waiting) {
        var to = waiting.target();
        jdbc.sql("""
                INSERT INTO item_relation(workspace_id,connection_id,from_item_id,kind,from_part,from_member,version,
                                          from_place,to_link,to_part,to_member,to_place,to_version)
                VALUES (?,?,?,'mentions',?,?,?,?,?,?,?,?,?)
                """)
                .params(workspace, connection, Long.parseLong(source.item()), source.part())
                .param(source.member().orElse(null))
                .params(source.version().orElseThrow(), waiting.sourcePlace(), to.key(), to.part())
                .param(to.member().orElse(null))
                .param(to.place().orElse(null))
                .param(to.version().orElse(null))
                .update();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void arrived(long workspace, long item, String key) {
        jdbc.sql("""
                DELETE FROM item_relation WHERE workspace_id=? AND to_link=? AND from_item_id=?
                """).params(workspace, key, item).update();
        jdbc.sql("""
                UPDATE item_relation SET to_item_id=?,to_link=NULL
                WHERE workspace_id=? AND to_link=?
                """).params(item, workspace, key).update();
    }

    private static SqlArrayValue text(List<Target> targets, Function<Target, @Nullable String> value) {
        return new SqlArrayValue("text", targets.stream().map(value).toArray());
    }

    @Transactional(readOnly = true)
    public boolean unresolved(long workspace, long connection, Address source) {
        return jdbc.sql("""
            SELECT EXISTS(SELECT 1 FROM item_relation WHERE workspace_id=? AND connection_id=? AND from_item_id=?
                AND from_part=? AND from_member IS NOT DISTINCT FROM CAST(? AS text)
                AND (CAST(? AS text) IS NULL OR version=?) AND to_link IS NOT NULL)
            """)
                .params(workspace, connection, Long.parseLong(source.item()), source.part())
                .param(source.member().orElse(null))
                .param(source.version().orElse(null))
                .param(source.version().orElse(null))
                .query(Boolean.class)
                .single();
    }

    public record Edge(
            long connectionId, Address source, String sourcePlace, Address target, Optional<String> targetPlace) {}

    @Transactional(readOnly = true)
    public List<Edge> links(long workspaceId, long connectionId, Follow query) {
        var root = query.root();
        var direction = query.incoming() ? """
                AND r.to_item_id=:item AND t.kind=:kind AND r.to_part=:part
                AND r.to_member IS NOT DISTINCT FROM CAST(:member AS text)
                AND (CAST(:version AS text) IS NULL OR r.to_version IS NULL OR r.to_version=:version)
                """ : """
                AND r.from_item_id=:item AND s.kind=:kind AND r.from_part=:part
                AND r.from_member IS NOT DISTINCT FROM CAST(:member AS text)
                AND (CAST(:version AS text) IS NULL OR r.version=:version)
                AND r.connection_id=:connection
                """;
        return jdbc.sql("""
                SELECT r.*,s.kind AS source_kind,t.kind AS target_kind
                FROM item_relation r
                JOIN item s ON s.workspace_id=r.workspace_id AND s.id=r.from_item_id AND s.removed_at IS NULL
                JOIN item t ON t.workspace_id=r.workspace_id AND t.id=r.to_item_id AND t.removed_at IS NULL
                WHERE r.workspace_id=:workspace AND r.kind=:relation
                """ + direction + " ORDER BY r.from_item_id,r.to_item_id,r.connection_id,r.id")
                .param("workspace", workspaceId)
                .param("connection", connectionId)
                .param("relation", query.relation())
                .param("item", Long.parseLong(root.item()))
                .param("kind", root.kind())
                .param("part", root.part())
                .param("member", root.member().orElse(null))
                .param("version", root.version().orElse(null))
                .query((row, index) -> new Edge(
                        row.getLong("connection_id"),
                        new Address(
                                row.getString("source_kind"),
                                row.getString("from_item_id"),
                                row.getString("from_part"),
                                Optional.ofNullable(row.getString("from_member")),
                                Optional.of(row.getString("version"))),
                        row.getString("from_place"),
                        new Address(
                                row.getString("target_kind"),
                                row.getString("to_item_id"),
                                row.getString("to_part"),
                                Optional.ofNullable(row.getString("to_member")),
                                Optional.ofNullable(row.getString("to_version"))),
                        Optional.ofNullable(row.getString("to_place"))))
                .list();
    }
}
