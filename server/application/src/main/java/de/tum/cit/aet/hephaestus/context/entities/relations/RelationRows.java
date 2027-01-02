package de.tum.cit.aet.hephaestus.context.entities.relations;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.Destination;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Follow;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.entities.relations.ItemRelations.Inventory;
import de.tum.cit.aet.hephaestus.context.entities.relations.ItemRelations.Target;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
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
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Repository
@RequiredArgsConstructor
public class RelationRows {
    private static final TypeReference<Map<String, String>> FIELDS = new TypeReference<>() {};

    private final JdbcClient jdbc;
    private final JsonMapper json;

    /** The part type of an end. A fact of the item itself has none. */
    static @Nullable String type(Address address) {
        return address.partType().map(PartType::wire).orElse(null);
    }

    /** The rows that one end names: each part of the item, each part of one type, or one part. */
    private static String end(String side) {
        return "(CAST(:part AS text) IS NULL OR (r." + side + "_part_type=:part"
                + " AND (CAST(:key AS text) IS NULL OR r." + side + "_part_key=:key)))";
    }

    /** A row has the version of the part that states it. An item can be in a version of its own beside that. */
    private static @Nullable String version(Address root) {
        return root.partType().isPresent() ? root.version().orElse(null) : null;
    }

    private static Address address(
            String kind, String item, @Nullable String type, @Nullable String key, @Nullable String version) {
        var address = Address.item(kind, item);
        if (type != null && key != null) address = address.part(PartType.of(type), key);
        return version == null ? address : address.at(version);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean replace(long workspaceId, long connectionId, Address source, String relation, List<Target> targets) {
        long item = Long.parseLong(source.item());
        // A link in a text is written as a pending link. What is written here is a fact that the tool states
        // about two items.
        if (!targets.isEmpty()
                && (source.partType().isPresent()
                        || targets.stream().anyMatch(t -> t.address().partType().isPresent())))
            throw new IllegalArgumentException("Expected a relation between two items");
        if (relation.equals("parent")) {
            if (targets.size() > 1 || source.partType().isPresent())
                throw new IllegalArgumentException("Expected one issue parent");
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
                DELETE FROM item_relation WHERE workspace_id=? AND connection_id=? AND from_item_id=? AND type=?
                    AND from_part_type IS NOT DISTINCT FROM CAST(? AS text)
                    AND (CAST(? AS text) IS NULL OR from_part_key=?)
                RETURNING coalesce(to_item_id,0)
                """)
                .params(workspaceId, connectionId, item, relation)
                .param(type(source))
                .param(source.partKey().orElse(null))
                .param(source.partKey().orElse(null))
                .query(Long.class)
                .set();
        if (targets.isEmpty()) return !previous.isEmpty();
        var ids = targets.stream().map(t -> Long.valueOf(t.address().item())).toList();
        int written = jdbc.sql("""
                INSERT INTO item_relation(workspace_id,connection_id,from_item_id,type,from_version,native_type,
                                          to_item_id,to_version,origin)
                SELECT i.workspace_id,?,?,?,?,nullif(t.native_type,?),i.id,t.version,'PROVIDER'
                FROM unnest(?,?,?,?) AS t(item_id,kind,version,native_type)
                JOIN item i ON i.workspace_id=? AND i.id=t.item_id AND i.kind=t.kind AND i.removed_at IS NULL
                WHERE EXISTS (
                    SELECT FROM item_connection c WHERE c.workspace_id=i.workspace_id AND c.item_id=i.id
                        AND c.connection_id=?)
                """)
                .params(
                        connectionId,
                        item,
                        relation,
                        source.version().orElseThrow(),
                        relation,
                        new SqlArrayValue("bigint", ids.toArray()),
                        text(targets, t -> t.address().kind()),
                        text(targets, t -> t.address().version().orElse(null)),
                        text(targets, Target::from),
                        workspaceId,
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
                    AND type=:type AND (CAST(:only AS bigint) IS NULL OR from_item_id=:only) AND\s""" + end + " RETURNING CASE WHEN from_item_id=:root THEN to_item_id ELSE from_item_id END")
                .param("workspace", workspace)
                .param("connection", connection)
                .param("type", side.relation)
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
                    INSERT INTO item_relation(workspace_id,connection_id,from_item_id,type,to_item_id,from_version,
                        origin)
                    SELECT a.workspace_id,a.connection_id,a.item_id,?,b.item_id,?,'PROVIDER'
                    FROM item_connection a JOIN item_connection b ON b.workspace_id=a.workspace_id
                        AND b.connection_id=a.connection_id AND b.server_id=a.server_id
                    WHERE a.workspace_id=? AND a.connection_id=? AND a.item_id=? AND b.item_id=?
                    """)
                    .params(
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
                    WHERE r.workspace_id=? AND r.connection_id=? AND r.type='parent'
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
                AND from_part_type=? AND type='mentions'
            """).params(workspace, connection, item, part).update();
    }

    /** @param from the key of the part that has the link */
    public record Pending(Destination target, String from) {}

    @Transactional(propagation = Propagation.MANDATORY)
    public void pending(long workspace, long connection, Address source, Pending waiting) {
        var to = waiting.target();
        // A key that does not fit the row names no part. The link then points to the item.
        var part = to.part().filter(ref -> Address.fits(ref.partKey()));
        jdbc.sql("""
                INSERT INTO item_relation(workspace_id,connection_id,from_item_id,type,from_part_type,from_part_key,
                                          from_version,to_link,to_part_type,to_part_key,to_version,origin)
                VALUES (?,?,?,'mentions',?,?,?,?,?,?,?,'TEXT')
                """)
                .params(
                        workspace,
                        connection,
                        Long.parseLong(source.item()),
                        source.partType().orElseThrow().wire(),
                        waiting.from(),
                        source.version().orElseThrow(),
                        to.key())
                .param(part.map(ref -> ref.partType().wire()).orElse(null))
                .param(part.map(ItemContent.PartRef::partKey).orElse(null))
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
            SELECT EXISTS(SELECT 1 FROM item_relation r
                WHERE r.workspace_id=:workspace AND r.connection_id=:connection AND r.from_item_id=:item
                AND\s""" + end("from") + """
                AND (CAST(:version AS text) IS NULL OR r.from_version=:version) AND r.to_link IS NOT NULL)
            """)
                .param("workspace", workspace)
                .param("connection", connection)
                .param("item", Long.parseLong(source.item()))
                .param("part", type(source))
                .param("key", source.partKey().orElse(null))
                .param("version", version(source))
                .query(Boolean.class)
                .single();
    }

    /**
     * One row of {@code relation_edge}. The source names the part that states the relation. A fact of the item has
     * no part.
     *
     * @param fields what the tool says about the relation itself, such as the values of a project item
     */
    public record Edge(long connectionId, Address source, Address target, Map<String, String> fields) {}

    @Transactional(readOnly = true)
    public List<Edge> links(long workspaceId, long connectionId, Follow query) {
        var root = query.root();
        var direction = query.incoming() ? """
                AND r.to_item_id=:item AND t.kind=:kind
                AND\s""" + end("to") + """
                AND (CAST(:version AS text) IS NULL OR r.to_version IS NULL OR r.to_version=:version)
                """ : """
                AND r.from_item_id=:item AND s.kind=:kind
                AND\s""" + end("from") + """
                AND (CAST(:version AS text) IS NULL OR r.from_version=:version)
                AND r.connection_id=:connection
                """;
        return jdbc.sql("""
                SELECT r.*,s.kind AS source_kind,t.kind AS target_kind
                FROM relation_edge r
                JOIN item s ON s.workspace_id=r.workspace_id AND s.id=r.from_item_id AND s.removed_at IS NULL
                JOIN item t ON t.workspace_id=r.workspace_id AND t.id=r.to_item_id AND t.removed_at IS NULL
                WHERE r.workspace_id=:workspace AND r.type=:relation
                """ + direction + " ORDER BY r.from_item_id,r.to_item_id,r.connection_id,r.key")
                .param("workspace", workspaceId)
                .param("connection", connectionId)
                .param("relation", query.relation())
                .param("item", Long.parseLong(root.item()))
                .param("kind", root.kind())
                .param("part", type(root))
                .param("key", root.partKey().orElse(null))
                .param("version", version(root))
                .query((row, index) -> {
                    var fields = row.getString("fields");
                    var target = address(
                            row.getString("target_kind"),
                            row.getString("to_item_id"),
                            row.getString("to_part_type"),
                            row.getString("to_part_key"),
                            row.getString("to_version"));
                    return new Edge(
                            row.getLong("connection_id"),
                            address(
                                    row.getString("source_kind"),
                                    row.getString("from_item_id"),
                                    row.getString("from_part_type"),
                                    row.getString("from_part_key"),
                                    row.getString("from_version")),
                            target,
                            fields == null ? Map.of() : json.readValue(fields, FIELDS));
                })
                .list();
    }
}
