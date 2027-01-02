package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.planning;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.planning.GitHubPlanningQueries.flag;
import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.planning.GitHubPlanningQueries.id;
import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.planning.GitHubPlanningQueries.incomplete;
import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.planning.GitHubPlanningQueries.optional;
import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.planning.GitHubPlanningQueries.text;
import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.planning.GitHubPlanningQueries.time;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections.EndedConnections;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemImports;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemText;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.label.LabelRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.planning.GitHubPlanning.Choice;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.planning.GitHubPlanning.ChoiceKey;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.planning.GitHubPlanning.Comment;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.planning.GitHubPlanning.Discussion;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.planning.GitHubPlanning.DiscussionLabel;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.planning.GitHubPlanning.Field;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.planning.GitHubPlanning.LabelKey;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.planning.GitHubPlanning.Membership;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.planning.GitHubPlanning.Node;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.planning.GitHubPlanning.Option;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.planning.GitHubPlanning.Project;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.planning.GitHubPlanning.Update;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.planning.GitHubPlanning.Value;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.planning.GitHubPlanningQueries.Plan;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.planning.GitHubPlanningQueries.Topic;
import de.tum.cit.aet.hephaestus.context.sync.scm.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.net.URI;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
public class GitHubPlanningRepository {
    private final JdbcClient jdbc;
    private final LabelRepository labels;
    private final ItemImports imports;
    private final ItemText words;
    private final EndedConnections endedConnections;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    private EntityManager entities() {
        return Objects.requireNonNull(entityManager);
    }

    public record Copy(WorkspaceConnectionRef source, ConnectionVersion version, Instant started) {
        public static Copy of(SourceGrant grant) {
            var c = grant.connection();
            return new Copy(
                    new WorkspaceConnectionRef(c.kind(), grant.workspaceId(), null, c.connectionId()),
                    new ConnectionVersion(c.lifecycleGeneration(), c.credentialGeneration()),
                    Instant.now());
        }

        long workspace() {
            return source.workspaceId();
        }

        long connection() {
            return source.connectionId();
        }

        Node key(JsonNode row) {
            return new Node(workspace(), connection(), id(row));
        }
    }

    public record Member(long item, String node) {}

    /**
     * No other connection reads these copies, and a new connection reads its own. So they also go with an end that no
     * erasure of the data follows. An erasure finds what Hephaestus derived from the items through these rows.
     */
    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void onDeactivated(ConnectionLifecycleEvent.Deactivated ended) {
        if (!IntegrationKind.GITHUB.equals(ended.kind())
                || endedConnections
                        .find(ended)
                        .filter(connection -> connection.eraseAfter() == null)
                        .isEmpty()) return;
        var source = new WorkspaceConnectionRef(ended.kind(), ended.workspaceId(), null, ended.connectionId());
        jdbc.sql("""
                SELECT item_id FROM github.discussion WHERE workspace_id=:workspace AND connection_id=:connection
                UNION SELECT item_id FROM github.project WHERE workspace_id=:workspace AND connection_id=:connection
                ORDER BY item_id
                """)
                .param("workspace", ended.workspaceId())
                .param("connection", ended.connectionId())
                .query(Long.class)
                .list()
                .forEach(item -> imports.withdraw(source, item));
    }

    @Transactional(readOnly = true)
    public List<Member> selected(Copy copy) {
        return selectedMembers(copy);
    }

    private List<Member> selectedMembers(Copy copy) {
        return jdbc.sql("""
                SELECT i.id,w.node_id FROM item_connection c
                JOIN item i ON i.workspace_id=c.workspace_id AND i.id=c.item_id AND i.removed_at IS NULL
                JOIN (
                    SELECT 'github.issue' AS kind,server_id,native_id,node_id FROM github.issue
                    WHERE deleted_at IS NULL AND NOT authored_text_erased
                    UNION ALL
                    SELECT 'github.pull_request',server_id,native_id,node_id FROM github.pull_request
                    WHERE deleted_at IS NULL AND NOT authored_text_erased
                ) w ON w.kind=i.kind AND w.server_id=i.server_id AND w.native_id=i.native_number
                WHERE c.workspace_id=? AND c.connection_id=? AND w.node_id IS NOT NULL
                """)
                .params(copy.workspace(), copy.connection())
                .query((r, n) -> new Member(r.getLong(1), r.getString(2)))
                .list();
    }

    private boolean erased(Copy copy, @Nullable String subject) {
        return subject != null
                && jdbc.sql("""
                SELECT public.person_identity_erased(server_id,?,'') FROM active_connection
                WHERE workspace_id=? AND connection_id=?
                """)
                        .params(subject, copy.workspace(), copy.connection())
                        .query(Boolean.class)
                        .single();
    }

    private static @Nullable String subject(JsonNode row, String name) {
        var value = row.path(name).path("databaseId");
        return value.isIntegralNumber() && value.asLong() > 0 ? value.asString() : null;
    }

    private static @Nullable LocalDate date(JsonNode row, String name) {
        String value = optional(row, name);
        return value == null ? null : LocalDate.parse(value);
    }

    private static int number(JsonNode node) {
        int value = node.path("number").asInt(-1);
        if (value <= 0) throw incomplete();
        return value;
    }

    static String page(JsonNode row, String path) {
        String url = text(row, "url");
        if (!url.equalsIgnoreCase("https://github.com/" + path + "/" + number(row))
                || !path.matches("[A-Za-z0-9._-]+/[A-Za-z0-9._-]+/(discussions|projects)")) throw incomplete();
        return url;
    }

    static String commentLink(JsonNode row, String page) {
        String url = text(row, "url");
        if (!url.startsWith(page) || !url.substring(page.length()).matches("#discussioncomment-[1-9][0-9]*"))
            throw incomplete();
        return url;
    }

    private ItemRef supply(Copy copy, String kind, String node, @Nullable Long parent) {
        // A newer refresh can withdraw the last copy while this one is still paging.
        boolean withdrawn = jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM item i JOIN active_connection a
                    ON a.workspace_id=i.workspace_id AND a.server_id=i.server_id
                    WHERE i.workspace_id=? AND a.connection_id=? AND i.kind=? AND i.native_id=?
                    AND i.removed_at>?)
                """)
                .params(copy.workspace(), copy.connection(), kind, node, Timestamp.from(copy.started()))
                .query(Boolean.class)
                .single();
        if (withdrawn) throw new IllegalStateException("A newer GitHub read withdrew the item");
        return imports.supply(copy.source(), copy.version(), new ItemKind(kind), node, parent);
    }

    private void index(
            ItemRef item, String url, Instant updated, String text, PartType type, Map<String, String> parts) {
        entities().flush();
        words.stored(
                item,
                updated.toString(),
                List.of(URI.create(url)),
                Map.of(PartType.TEXT, Map.of("text", text), type, parts));
    }

    private record RepositoryItem(long item, long server, long repository, String path) {}

    public void discussions(Copy copy, long repository, List<Topic> topics) {
        var parent = jdbc.sql("""
                SELECT i.id,i.server_id,g.id,g.name_with_owner FROM item i JOIN item_connection c ON c.workspace_id=i.workspace_id AND c.item_id=i.id
                JOIN github.connected_repository r ON r.workspace_id=c.workspace_id AND r.connection_id=c.connection_id
                    AND r.server_id=i.server_id AND r.native_id=i.native_number
                JOIN github.repository g ON g.server_id=r.server_id AND g.native_id=r.native_id AND g.name_with_owner=r.name_with_owner
                WHERE c.workspace_id=? AND c.connection_id=? AND r.native_id=? AND i.kind='github.repository'
                    AND i.removed_at IS NULL AND r.unavailable_since IS NULL
                """)
                .params(copy.workspace(), copy.connection(), repository)
                .query((r, n) -> new RepositoryItem(r.getLong(1), r.getLong(2), r.getLong(3), r.getString(4)))
                .optional()
                .orElse(null);
        if (parent == null) return;
        var old = jdbc.sql("""
                DELETE FROM github.discussion d USING item_connection c
                WHERE d.workspace_id=? AND d.connection_id=? AND c.parent_item_id=?
                    AND c.workspace_id=d.workspace_id AND c.connection_id=d.connection_id AND c.item_id=d.item_id
                RETURNING d.item_id,d.observed_at
                """)
                .params(copy.workspace(), copy.connection(), parent.item())
                .query((row, n) ->
                        previous(copy, row.getLong(1), row.getTimestamp(2).toInstant()))
                .set();
        var remaining = new HashSet<>(old);
        for (Topic topic : topics) {
            var row = topic.topic();
            String author = subject(row, "author");
            if (erased(copy, author)) continue;
            var item = supply(copy, ItemKind.GITHUB_DISCUSSION, id(row), parent.item());
            remaining.remove(item.itemId());
            var commentText = new LinkedHashMap<String, String>();
            String title = text(row, "title");
            String body = Objects.requireNonNull(optional(row, "body"));
            var category = row.path("category");
            String answer = row.path("answer").isNull() ? null : id(row.path("answer"));
            String url = page(row, parent.path() + "/discussions");
            var comments = new ArrayList<Comment>();
            for (var reply : topic.comments()) {
                Instant deleted = reply.path("deletedAt").isNull() ? null : time(reply, "deletedAt");
                String writer = deleted == null ? subject(reply, "author") : null;
                boolean hidden = deleted != null || erased(copy, writer);
                String thread = reply.has("replyTo") ? id(reply.path("replyTo")) : null;
                String content = hidden ? null : Objects.requireNonNull(optional(reply, "body"));
                if (content != null) commentText.put(id(reply), content);
                comments.add(new Comment(
                        copy.key(reply),
                        item.itemId(),
                        thread,
                        deleted,
                        hidden ? null : writer,
                        content,
                        time(reply, "createdAt"),
                        time(reply, "updatedAt"),
                        commentLink(reply, url)));
            }
            if (answer != null && !commentText.containsKey(answer)) answer = null;
            String chosen = subject(row, "answerChosenBy");
            if (answer == null || erased(copy, chosen)) chosen = null;
            var updated = time(row, "updatedAt");
            entities()
                    .persist(new Discussion(
                            copy.key(row),
                            item.itemId(),
                            number(row),
                            author,
                            title,
                            body,
                            id(category),
                            text(category, "name"),
                            flag(category, "isAnswerable"),
                            answer,
                            chosen,
                            chosen == null || row.path("answerChosenAt").isNull() ? null : time(row, "answerChosenAt"),
                            flag(row, "closed"),
                            time(row, "createdAt"),
                            updated,
                            copy.started(),
                            url));
            for (var label : topic.labels()) {
                var name = text(label, "name");
                labels.insertIfAbsent(null, parent.server(), name, text(label, "color"), parent.repository());
                long labelId = labels.findByRepositoryIdAndName(parent.repository(), name)
                        .map(stored -> stored.getId())
                        .orElseThrow(GitHubPlanningQueries::incomplete);
                entities()
                        .persist(new DiscussionLabel(
                                new LabelKey(copy.workspace(), copy.connection(), id(row), labelId)));
            }
            comments.forEach(entities()::persist);
            index(
                    item,
                    url,
                    updated,
                    String.join("\n", title, text(category, "name"), body),
                    PartType.COMMENT,
                    commentText);
        }
        remaining.forEach(item -> imports.withdraw(copy.source(), item));
    }

    private static long previous(Copy copy, long item, Instant observed) {
        if (observed.isAfter(copy.started())) throw new IllegalStateException("A newer GitHub read committed");
        return item;
    }

    /** A project that became private must disappear even if the next project fails midway through its fields. */
    public void withdrawMissing(Copy copy, Set<String> visible) {
        var missing = jdbc.sql("""
                SELECT item_id,observed_at FROM github.project
                WHERE workspace_id=? AND connection_id=? AND NOT (id=ANY(?)) ORDER BY item_id
                """)
                .params(copy.workspace(), copy.connection(), new SqlArrayValue("varchar", visible.toArray()))
                .query((r, n) -> previous(copy, r.getLong(1), r.getTimestamp(2).toInstant()))
                .list();
        missing.forEach(item -> imports.withdraw(copy.source(), item));
    }

    public void projects(Copy copy, List<Plan> plans) {
        var members = new HashMap<String, Member>();
        for (var member : selectedMembers(copy)) members.put(member.node(), member);
        var old = jdbc.sql("""
                DELETE FROM github.project WHERE workspace_id=? AND connection_id=? RETURNING item_id,observed_at
                """)
                .params(copy.workspace(), copy.connection())
                .query((row, n) ->
                        previous(copy, row.getLong(1), row.getTimestamp(2).toInstant()))
                .set();
        var remaining = new HashSet<>(old);
        for (var plan : plans) {
            var row = plan.project();
            String creator = subject(row, "creator");
            if (!flag(row, "public") || erased(copy, creator)) continue;
            var item = supply(copy, ItemKind.GITHUB_PROJECT, id(row), null);
            remaining.remove(item.itemId());
            String url = page(row, "orgs/" + text(row.path("owner"), "login") + "/projects");
            var updated = time(row, "updatedAt");
            var project = new Project(
                    copy.key(row),
                    item.itemId(),
                    id(row.path("owner")),
                    number(row),
                    creator,
                    text(row, "title"),
                    optional(row, "shortDescription"),
                    optional(row, "readme"),
                    flag(row, "closed"),
                    time(row, "createdAt"),
                    updated,
                    copy.started(),
                    url);
            entities().persist(project);
            var updateText = new LinkedHashMap<String, String>();
            var description = new ArrayList<String>();
            description.add(text(row, "title"));
            if (project.description != null) description.add(project.description);
            if (project.readme != null) description.add(project.readme);
            var names = new HashMap<ChoiceKey, String>();
            for (var field : plan.fields()) field(copy, item.itemId(), field, names);
            for (var update : plan.updates()) {
                String writer = subject(update, "creator");
                if (erased(copy, writer)) continue;
                var body = optional(update, "body");
                if (body != null) updateText.put(id(update), body);
                entities()
                        .persist(new Update(
                                copy.key(update),
                                item.itemId(),
                                writer,
                                body,
                                optional(update, "status"),
                                date(update, "startDate"),
                                date(update, "targetDate"),
                                time(update, "createdAt"),
                                time(update, "updatedAt")));
            }
            for (var entry : plan.items()) {
                JsonNode membership = entry.item();
                var member = members.get(id(membership.path("content")));
                if (member == null) continue;
                entities()
                        .persist(new Membership(
                                copy.key(membership),
                                item.itemId(),
                                member.item(),
                                flag(membership, "isArchived"),
                                time(membership, "updatedAt")));
                for (var value : entry.fields()) value(copy, id(membership), value, names);
            }
            index(item, url, updated, String.join("\n", description), GitHubPlanning.STATUS, updateText);
        }
        remaining.forEach(item -> imports.withdraw(copy.source(), item));
    }

    private void field(Copy copy, long project, JsonNode field, Map<ChoiceKey, String> names) {
        entities()
                .persist(new Field(
                        copy.key(field),
                        project,
                        text(field, "name"),
                        text(field, "dataType"),
                        field.hasNonNull("issueField") ? id(field.path("issueField")) : null));
        for (String key : List.of("options", "multiSelectOptions"))
            for (var option : field.path(key)) choice(copy, field, option, text(option, "name"), null, null, names);
        for (String key : List.of("iterations", "completedIterations"))
            for (var iteration : field.path("configuration").path(key))
                choice(
                        copy,
                        field,
                        iteration,
                        text(iteration, "title"),
                        date(iteration, "startDate"),
                        iteration.path("duration").asInt(),
                        names);
    }

    private void choice(
            Copy copy,
            JsonNode field,
            JsonNode option,
            String name,
            @Nullable LocalDate start,
            @Nullable Integer duration,
            Map<ChoiceKey, String> names) {
        var key = new ChoiceKey(copy.workspace(), copy.connection(), id(field), id(option));
        names.put(key, name);
        entities().persist(new Choice(key, name, start, duration));
    }

    private void value(Copy copy, String membership, JsonNode row, Map<ChoiceKey, String> names) {
        // GitHub also gives the title of the member as a value. It is the text of the member's author.
        if (!row.has("id") || !GitHubPlanning.VALUES.contains(text(row.path("field"), "dataType"))) return;
        String creator = subject(row, "creator");
        if (erased(copy, creator)) return;
        String field = id(row.path("field"));
        var number = row.path("number");
        var chosen = new ArrayList<String>();
        for (String key : List.of("optionId", "iterationId")) if (row.path(key).isString()) chosen.add(text(row, key));
        for (var option : row.path("options")) chosen.add(id(option));
        var options = new ArrayList<Option>();
        for (String option : chosen) {
            var name = names.get(new ChoiceKey(copy.workspace(), copy.connection(), field, option));
            if (name == null) throw incomplete();
            options.add(new Option(option, name));
        }
        entities()
                .persist(new Value(
                        copy.key(row),
                        membership,
                        field,
                        creator,
                        row.has("text") ? optional(row, "text") : null,
                        number.isNumber() ? number.decimalValue() : null,
                        row.has("date") ? date(row, "date") : null,
                        options.isEmpty() ? null : options,
                        time(row, "updatedAt")));
    }
}
