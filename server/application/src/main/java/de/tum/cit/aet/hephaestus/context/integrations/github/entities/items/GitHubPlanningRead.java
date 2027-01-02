package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import static de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind.GITHUB_DISCUSSION;
import static de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind.GITHUB_PROJECT;
import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.planning.GitHubPlanning.STATUS;
import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.planning.GitHubPlanning.VALUES;
import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.planning.GitHubPlanning.VIEW;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Find;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Located;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads.ItemAccess;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartList;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PublicRepositoryVisibility;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.context.evidence.capture.CapturedReferences;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.net.URI;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.JdbcUtils;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
@ConditionalOnServerRole
@Transactional(readOnly = true)
@RequiredArgsConstructor
class GitHubPlanningRead {

    private final JdbcClient jdbc;
    private final PublicRepositoryVisibility freshness;

    static boolean supports(String kind) {
        return GITHUB_DISCUSSION.equals(kind) || GITHUB_PROJECT.equals(kind);
    }

    private static final String VISIBLE = """
            SELECT i.id,i.kind,i.native_id,c.connection_id,i.server_id,actor.connection_id=c.connection_id AS acting,
                w.*,r.id AS repository_id, answer.id AS answer_id,
                (answer.id IS NOT NULL AND w.chosen_by_subject IS NOT NULL
                  AND NOT public.person_identity_erased(i.server_id,w.chosen_by_subject,'')) AS has_chooser
            FROM item i JOIN item_connection c ON c.workspace_id=i.workspace_id AND c.item_id=i.id
            LEFT JOIN item_actor actor ON actor.acting AND actor.workspace_id=i.workspace_id AND actor.item_id=i.id
            JOIN active_connection a ON a.workspace_id=c.workspace_id AND a.connection_id=c.connection_id
                AND a.server_id=i.server_id AND a.kind='GITHUB'
            JOIN (
                SELECT workspace_id,connection_id AS copy_id,item_id,'github.discussion' AS source_kind,
                    title,body,NULL::text AS readme,author_subject,number,closed,url,created_at,updated_at,observed_at,
                    category,answerable,answer_id AS chosen_comment,chosen_by_subject,answer_chosen_at
                FROM github.discussion
                UNION ALL
                SELECT workspace_id,connection_id,item_id,'github.project',title,description,readme,creator_subject,
                    number,closed,url,created_at,updated_at,observed_at,NULL,NULL,NULL,NULL,NULL
                FROM github.project
            ) w ON w.workspace_id=c.workspace_id AND w.copy_id=c.connection_id AND w.item_id=i.id AND w.source_kind=i.kind
            LEFT JOIN github.discussion_comment answer ON answer.workspace_id=c.workspace_id
                AND answer.connection_id=c.connection_id AND answer.item_id=i.id AND answer.id=w.chosen_comment
                AND answer.deleted_at IS NULL AND answer.body IS NOT NULL
                AND (answer.author_subject IS NULL OR NOT public.person_identity_erased(i.server_id,answer.author_subject,''))
            LEFT JOIN item parent ON parent.workspace_id=c.workspace_id AND parent.id=c.parent_item_id
                AND parent.kind='github.repository' AND parent.removed_at IS NULL AND parent.server_id=i.server_id
            LEFT JOIN github.repository r ON r.server_id=parent.server_id AND r.native_id=parent.native_number
            LEFT JOIN github.connected_repository cr ON cr.workspace_id=c.workspace_id AND cr.connection_id=c.connection_id
                AND cr.server_id=r.server_id AND cr.native_id=r.native_id AND cr.name_with_owner=r.name_with_owner
            WHERE i.workspace_id=? AND c.connection_id=? AND i.removed_at IS NULL AND w.title IS NOT NULL
                AND (? OR i.id=ANY(?))
                AND w.observed_at >= a.repository_access_changed_at
                AND w.observed_at BETWEEN statement_timestamp()-make_interval(secs => ?) AND statement_timestamp()
                AND (w.author_subject IS NULL OR NOT public.person_identity_erased(i.server_id,w.author_subject,''))
                AND ((i.kind='github.project' AND c.parent_item_id IS NULL)
                    OR (i.kind='github.discussion' AND cr.id IS NOT NULL AND cr.unavailable_since IS NULL
                        AND (? OR r.id=ANY(?))))
            """;

    private JdbcClient.StatementSpec bind(JdbcClient.StatementSpec query, ItemAccess<GitHubScope> access) {
        var scope = access.parameters();
        return GitHubSelection.permitted(query.params(scope.workspaceId(), scope.connectionId()), access)
                .params(freshness.maxAgeSeconds(), scope.system(), scope.repositories(Feature.ISSUES));
    }

    public List<Located> find(List<ItemAccess<GitHubScope>> access, Find find) {
        if (access.isEmpty()) return List.of();
        String terms = find.filter().strip();
        String copy =
                "SELECT candidate.*, candidate.id IN (SELECT * FROM public.matching_items(?,?,?)) AS matched FROM ("
                        + VISIBLE + " AND i.kind=?) candidate";
        String copies = String.join(" UNION ALL ", Collections.nCopies(access.size(), copy));
        var query = jdbc.sql("WITH copies AS (" + copies + """
                ), chosen AS (
                    SELECT DISTINCT ON (id) * FROM copies ORDER BY id,acting DESC NULLS LAST,connection_id
                )
                SELECT id,kind,connection_id FROM chosen w
                WHERE matched OR strpos(lower(w.url || ' #' || w.number || ' ' || w.title),lower(?))>0
                   OR (w.kind='github.discussion' AND EXISTS (
                        SELECT FROM github.discussion_label dl JOIN github.label l ON l.id=dl.label_id AND l.repository_id=w.repository_id
                        WHERE dl.workspace_id=w.workspace_id AND dl.connection_id=w.connection_id AND dl.discussion_id=w.native_id
                          AND strpos(lower(l.name),lower(?))>0))
                ORDER BY id LIMIT ? OFFSET ?
                """);
        for (var grant : access) {
            var scope = grant.parameters();
            query.params(scope.workspaceId(), scope.connectionId(), terms);
            bind(query, grant).param(find.kind());
        }
        return query.params(terms, terms, find.page().limit() + 1, find.page().offset())
                .query((r, n) -> new Located(r.getLong("connection_id"), address(r)))
                .list();
    }

    private static Address address(ResultSet row) throws SQLException {
        return Address.item(row.getString("kind"), row.getString("id"));
    }

    public Optional<String> visibility(ItemAccess<GitHubScope> access, Address address) {
        String part = "";
        if (address.partKey().isPresent() && address.is(PartType.COMMENT)) part = """
                AND EXISTS (SELECT FROM github.discussion_comment x
                    WHERE x.workspace_id=c.workspace_id AND x.connection_id=c.connection_id AND x.item_id=i.id
                      AND x.id=? AND x.body IS NOT NULL AND x.deleted_at IS NULL
                      AND (x.author_subject IS NULL OR NOT public.person_identity_erased(i.server_id,x.author_subject,'')))
                """;
        if (address.partKey().isPresent() && address.is(STATUS)) part = """
                AND EXISTS (SELECT FROM github.project_status_update x
                    WHERE x.workspace_id=c.workspace_id AND x.connection_id=c.connection_id AND x.item_id=i.id
                      AND x.id=? AND (x.body IS NOT NULL OR x.status IS NOT NULL)
                      AND (x.creator_subject IS NULL OR NOT public.person_identity_erased(i.server_id,x.creator_subject,'')))
                """;
        var query = bind(jdbc.sql(VISIBLE + " AND i.kind=? AND i.id::text=? " + part), access)
                .params(address.kind(), address.item());
        if (!part.isEmpty()) query.param(address.partKey().orElseThrow());
        return query.query((row, n) -> {
                    long repository = row.getLong("repository_id");
                    if (repository != 0) CapturedReferences.repository(repository);
                    return "github:" + address.kind() + ":" + address.item();
                })
                .optional();
    }

    public Optional<Address> comment(ItemAccess<GitHubScope> access, URI link) {
        return bind(jdbc.sql("WITH visible AS (" + VISIBLE + """
                )
                SELECT v.id,v.kind,c.id AS comment FROM visible v JOIN github.discussion_comment c
                  ON c.workspace_id=v.workspace_id AND c.connection_id=v.connection_id AND c.item_id=v.id
                WHERE v.kind='github.discussion' AND c.body IS NOT NULL AND c.deleted_at IS NULL
                  AND c.url=? AND v.url=split_part(c.url,'#',1)
                  AND (c.author_subject IS NULL OR NOT public.person_identity_erased(v.server_id,c.author_subject,''))
                """), access)
                .param(link.toString())
                .query((r, n) -> address(r).part(PartType.COMMENT, r.getString("comment")))
                .optional();
    }

    public URI link(ItemAccess<GitHubScope> access, Address address) {
        var row = root(access, address).orElseThrow(SecurityException::new);
        if (address.partType().filter(VIEW::equals).isPresent()
                && address.partKey().isPresent()) {
            return URI.create(row.url() + "/views/" + address.partKey().orElseThrow());
        }
        if (address.partType().filter(PartType.COMMENT::equals).isEmpty()
                || address.partKey().isEmpty()) return row.url();
        var scope = access.parameters();
        return jdbc.sql("""
                SELECT url FROM github.discussion_comment
                WHERE workspace_id=? AND connection_id=? AND item_id=? AND id=? AND body IS NOT NULL AND deleted_at IS NULL
                  AND (author_subject IS NULL OR NOT public.person_identity_erased(?,author_subject,''))
                """)
                .params(
                        scope.workspaceId(),
                        scope.connectionId(),
                        Long.parseLong(address.item()),
                        address.partKey().orElseThrow(),
                        row.server())
                .query((r, n) -> URI.create(r.getString("url")))
                .optional()
                .orElseThrow(SecurityException::new);
    }

    public long count(ItemAccess<GitHubScope> access) {
        return bind(jdbc.sql("SELECT count(*) FROM (" + VISIBLE + ") copies"), access)
                .query(Long.class)
                .single();
    }

    public Optional<Address> parse(ItemAccess<GitHubScope> access, URI link) {
        return bind(jdbc.sql(VISIBLE + " AND w.url=?"), access)
                .param(link.toString())
                .query((r, n) -> address(r))
                .optional();
    }

    record Root(
            Address address,
            String node,
            long server,
            long repository,
            URI url,
            ItemContent content,
            ItemContent.Part text) {}

    public List<Root> list(ItemAccess<GitHubScope> access, int offset, int limit) {
        return bind(jdbc.sql(VISIBLE + " ORDER BY i.id LIMIT ? OFFSET ?"), access)
                .params(limit, offset)
                .query((r, n) -> read(access.parameters(), r))
                .list();
    }

    public Optional<Root> one(ItemAccess<GitHubScope> access, String item) {
        return bind(jdbc.sql(VISIBLE + " AND i.id::text=?"), access)
                .param(item)
                .query((r, n) -> read(access.parameters(), r))
                .optional();
    }

    private Root read(GitHubScope scope, ResultSet r) throws SQLException {
        var address = address(r);
        long server = r.getLong("server_id");
        var fields = fields(
                r,
                "title",
                "number",
                "closed",
                "category",
                "answerable",
                "answer_id",
                "url",
                "created_at",
                "updated_at");
        var people = new ArrayList<ItemContent.Person>();
        String writer = r.getString("author_subject");
        String chooser = r.getBoolean("has_chooser") ? r.getString("chosen_by_subject") : null;
        if (writer != null)
            people.add(
                    new ItemContent.Person(ItemContent.Person.AUTHOR, new PersonIdentity(server, writer, null), null));
        if (chooser != null) {
            people.add(new ItemContent.Person(
                    ItemContent.Person.ANSWER_CHOSEN_BY, new PersonIdentity(server, chooser, null), null));
            put(fields, "answerChosenAt", r.getString("answer_chosen_at"));
        }
        if (GITHUB_PROJECT.equals(address.kind())) definitions(scope, r.getLong("id"), fields);
        else
            jdbc.sql("""
                SELECT l.name FROM github.discussion_label dl JOIN github.label l ON l.id=dl.label_id
                WHERE dl.workspace_id=? AND dl.connection_id=? AND dl.discussion_id=? AND l.repository_id=? ORDER BY l.name
                """)
                    .params(
                            scope.workspaceId(),
                            scope.connectionId(),
                            r.getString("native_id"),
                            r.getLong("repository_id"))
                    .query((label, n) -> {
                        fields.put("label:" + n, label.getString("name"));
                        return n;
                    })
                    .list();
        var text = authored(r, server, PartType.TEXT, "text", "readme");
        var digest =
                new CanonicalDigest().add(address.kind()).add(address.item()).add(text.content());
        new TreeMap<>(fields).forEach((key, value) -> digest.add(key).add(value));
        new TreeMap<>(text.fields()).forEach((key, value) -> digest.add(key).add(value));
        people.forEach(person -> digest.add(person.role()).add(person.identity().subject()));
        var content = new ItemContent(address.item(), digest.hex(), fields, people, Map.of());
        return new Root(
                address,
                r.getString("native_id"),
                server,
                r.getLong("repository_id"),
                URI.create(r.getString("url")),
                content,
                text);
    }

    public Optional<Root> root(ItemAccess<GitHubScope> access, Address address) {
        return one(access, address.item())
                .filter(row -> row.address().kind().equals(address.kind()))
                .map(row -> {
                    if (row.repository() != 0) CapturedReferences.repository(row.repository());
                    return row;
                });
    }

    private static void put(Map<String, String> fields, String name, @Nullable String value) {
        if (value != null) fields.put(name, value);
    }

    private static Map<String, String> fields(ResultSet row, String... names) throws SQLException {
        var fields = new LinkedHashMap<String, String>();
        for (String name : names) put(fields, JdbcUtils.convertUnderscoreNameToPropertyName(name), row.getString(name));
        return fields;
    }

    private static ItemContent.Part authored(ResultSet row, long server, PartType type, String key, String... names)
            throws SQLException {
        var part = new ItemContent.Part(
                        type,
                        key,
                        row.getString("updated_at"),
                        ItemContent.Format.TEXT,
                        row.getString("body") == null ? "" : row.getString("body"))
                .fields(fields(row, names));
        var subject = row.getString("author_subject");
        if (subject != null)
            part = part.by(
                    new PersonIdentity(server, subject, null),
                    null,
                    row.getTimestamp("created_at").toInstant());
        if (type.equals(PartType.COMMENT) && row.getString("parent_id") != null)
            part = part.in(new ItemContent.PartRef(PartType.COMMENT, row.getString("parent_id")));
        return part;
    }

    public Optional<PartList> parts(ItemAccess<GitHubScope> access, Address address) {
        return root(access, address).map(row -> {
            var scope = access.parameters();
            long item = Long.parseLong(address.item());
            var type = address.partType().orElseThrow();
            List<ItemContent.Part> parts;
            if (type.equals(PartType.TEXT)) parts = List.of(row.text());
            else if (type.equals(PartType.COMMENT))
                parts = jdbc.sql("""
                        SELECT id,parent_id,author_subject,body,created_at,updated_at,url FROM github.discussion_comment
                        WHERE workspace_id=? AND connection_id=? AND item_id=? AND body IS NOT NULL AND deleted_at IS NULL
                          AND (author_subject IS NULL OR NOT public.person_identity_erased(?,author_subject,''))
                        ORDER BY created_at,id
                        """)
                        .params(scope.workspaceId(), scope.connectionId(), item, row.server())
                        .query((r, n) ->
                                authored(r, row.server(), type, r.getString("id"), "created_at", "updated_at", "url"))
                        .list();
            else if (type.equals(STATUS))
                parts = jdbc.sql("""
                        SELECT id,creator_subject AS author_subject,body,status,start_date,target_date,created_at,updated_at
                        FROM github.project_status_update WHERE workspace_id=? AND connection_id=? AND item_id=?
                          AND (body IS NOT NULL OR status IS NOT NULL)
                          AND (creator_subject IS NULL OR NOT public.person_identity_erased(?,creator_subject,''))
                        ORDER BY created_at DESC,id
                        """)
                        .params(scope.workspaceId(), scope.connectionId(), item, row.server())
                        .query((r, n) -> authored(
                                r,
                                row.server(),
                                type,
                                r.getString("id"),
                                "status",
                                "start_date",
                                "target_date",
                                "created_at",
                                "updated_at"))
                        .list();
            else parts = List.of();
            return new PartList(parts, Optional.empty()).digested(address);
        });
    }

    private void definitions(GitHubScope scope, long project, Map<String, String> fields) {
        jdbc.sql("""
                SELECT f.id,f.name,f.data_type,f.issue_field_id,o.id AS option_id,o.name AS option_name,o.start_date,o.duration
                FROM github.project_field f LEFT JOIN github.project_field_option o ON o.workspace_id=f.workspace_id
                    AND o.connection_id=f.connection_id AND o.field_id=f.id
                WHERE f.workspace_id=? AND f.connection_id=? AND f.item_id=? ORDER BY f.id,o.start_date,o.id
                """)
                .params(scope.workspaceId(), scope.connectionId(), project)
                .query((r, n) -> {
                    var key = "field:" + r.getString("id") + ":";
                    put(fields, key + "name", r.getString("name"));
                    put(fields, key + "type", r.getString("data_type"));
                    put(fields, key + "issueFieldId", r.getString("issue_field_id"));
                    if (r.getString("issue_field_id") != null) {
                        put(
                                fields,
                                key + "source",
                                "The issue holds this value. The Project read does not include it.");
                    } else if (!VALUES.contains(r.getString("data_type")))
                        put(fields, key + "source", "Open the member item to read this value.");
                    String option = r.getString("option_id");
                    if (option != null) {
                        put(fields, key + option + ":name", r.getString("option_name"));
                        put(fields, key + option + ":start", r.getString("start_date"));
                        put(fields, key + option + ":duration", r.getString("duration"));
                    }
                    return n;
                })
                .list();
    }
}
