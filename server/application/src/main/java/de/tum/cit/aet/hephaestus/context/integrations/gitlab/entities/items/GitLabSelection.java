package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.access.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.context.access.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.context.access.spi.RepositoryReadAccess.Source;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Find;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Located;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads.ItemAccess;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation.Actor;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartList;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm.git.GitChanges;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.DiscussionEntries;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PublicRepositoryVisibility;
import de.tum.cit.aet.hephaestus.context.evidence.capture.CapturedReferences;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabWorkRequests.Subject;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.KeyedHash;
import de.tum.cit.aet.hephaestus.platform.security.StoredSystemSecrets;
import java.net.URI;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
class GitLabSelection implements AccessRule<GitLabSelection.Scope> {
    private static final String REVIEW_KEY = "gitlab-review-member";

    private final RepositoryReadAccess access;
    private final JdbcClient jdbc;
    private final PublicRepositoryVisibility visibility;
    private final StoredSystemSecrets secrets;

    record Scope(
            long workspaceId,
            long connectionId,
            boolean system,
            Map<Source, Set<Feature>> features,
            URI origin,
            boolean internalChecks)
            implements AccessRule.AccessParameters {
        SqlArrayValue repositories(Feature feature) {
            return new SqlArrayValue(
                    "bigint",
                    features.entrySet().stream()
                            .filter(entry -> entry.getKey().connectionId() == connectionId
                                    && entry.getValue().contains(feature)
                                    && (feature != Feature.FILES
                                            || entry.getValue().contains(Feature.CHANGES)))
                            .map(entry -> entry.getKey().repositoryId())
                            .toArray());
        }
    }

    @Override
    public Scope decide(Reader reader, Request request) {
        boolean system = reader.accountId() == 0;
        if (system && !Set.of("WORK", "SHARED", "REVIEW").contains(request.purpose()))
            throw new SecurityException("No GitLab reader");
        return new Scope(
                reader.workspaceId(),
                reader.connectionId(),
                system,
                system ? Map.of() : access.features(reader.workspaceId(), reader.accountId()),
                URI.create(reader.origin()),
                system && request.purpose().equals("WORK"));
    }

    record Work(
            Receiver receiver,
            String id,
            String kind,
            long nativeId,
            long projectId,
            String path,
            int iid,
            long row,
            long repositoryId,
            String version,
            String updated,
            String title,
            String body,
            Set<PersonIdentity> writers,
            @Nullable String state,
            @Nullable Instant createdAt,
            @Nullable Instant closedAt,
            @Nullable Instant mergedAt,
            @Nullable Boolean mergedByAuthor,
            @Nullable String base) {
        Address address() {
            return Address.item(kind, id).at(updated);
        }

        Subject subject() {
            return new Subject(projectId, iid, ItemKind.GITLAB_MERGE_REQUEST.equals(kind));
        }

        GitChanges.Change change() {
            return new GitChanges.Change(
                    receiver, IntegrationKind.GITLAB, repositoryId, path, iid, base, version, writers);
        }

        @Override
        public String toString() {
            return kind + " " + id;
        }
    }

    private static final String SUBJECTS = """
            SELECT i.id,w.native_id,r.native_id AS native_project_id,r.path_with_namespace,w.iid,i.kind,
                   w.id AS row_id, r.id AS project_id, i.server_id, w.head_sha, w.updated_at, w.title, w.description,
                   upper(w.state) AS state, w.created_at, w.closed_at, w.merged_at, w.merged_by_author,w.base_sha,
                   a.native_number AS author, a.type AS author_type, c.connection_id, actor.connection_id=c.connection_id AS acting
            FROM item i JOIN item_connection c ON c.workspace_id=i.workspace_id AND c.item_id=i.id
            JOIN active_connection active ON active.workspace_id=c.workspace_id
                AND active.connection_id=c.connection_id AND active.server_id=i.server_id AND active.kind='GITLAB'
            JOIN item root ON root.workspace_id=c.workspace_id AND root.id=c.parent_item_id
                AND root.kind='gitlab.project' AND root.removed_at IS NULL
            LEFT JOIN root_actor actor ON actor.acting AND actor.workspace_id=root.workspace_id AND actor.item_id=root.id
            JOIN gitlab.project r ON r.server_id=root.server_id AND r.native_id=root.native_number
            JOIN gitlab.connected_project selected ON selected.workspace_id=c.workspace_id
                AND selected.connection_id=c.connection_id AND selected.server_id=r.server_id
                AND selected.native_id=r.native_id AND selected.path_with_namespace=r.path_with_namespace
            JOIN (
                SELECT 'gitlab.merge_request' AS kind,project_id,native_id,
                       iid,id,head_sha,updated_at,title,description,author_id,server_id,
                       state,created_at,closed_at,merged_at,author_id=merge_user_id AS merged_by_author,base_sha,
                       deleted_at IS NOT NULL OR authored_text_erased AS hidden
                FROM gitlab.merge_request
                UNION ALL
                SELECT 'gitlab.work_item',project_id,native_id,
                       iid,id,NULL,updated_at,title,description,author_id,server_id,
                       state,created_at,closed_at,NULL,NULL,NULL,
                       confidential OR deleted_at IS NOT NULL OR authored_text_erased
                FROM gitlab.issue
            ) w ON w.kind=i.kind AND w.server_id=i.server_id AND w.project_id=r.id AND w.native_id=i.native_number
                AND NOT w.hidden
            LEFT JOIN public.provider_user a ON a.id=w.author_id AND a.server_id=w.server_id
            WHERE (a.id IS NULL OR NOT public.person_identity_erased(a.server_id,a.provider_user_key,''))
              AND i.workspace_id=? AND c.connection_id=? AND i.removed_at IS NULL
              AND i.server_id=r.server_id AND w.updated_at IS NOT NULL
            """;

    private static final String VISIBLE = SUBJECTS + """
            AND (? OR i.id=ANY(?))
            AND (? OR (i.kind='gitlab.work_item' AND r.id=ANY(?))
                   OR (i.kind='gitlab.merge_request' AND r.id=ANY(?)))
            """;

    private JdbcClient.StatementSpec visible(ItemAccess<Scope> grant, boolean files, String filter) {
        return bind(jdbc.sql(VISIBLE + filter), grant, files);
    }

    private static JdbcClient.StatementSpec bind(
            JdbcClient.StatementSpec query, ItemAccess<Scope> grant, boolean files) {
        var scope = grant.parameters();
        return query.params(
                scope.workspaceId(),
                scope.connectionId(),
                grant.permitted().isEmpty(),
                new SqlArrayValue(
                        "bigint",
                        grant.permitted().orElse(Set.of()).stream()
                                .map(Long::valueOf)
                                .toArray()),
                scope.system(),
                scope.repositories(Feature.ISSUES),
                scope.repositories(files ? Feature.FILES : Feature.CHANGES));
    }

    private static Receiver receiver(ItemAccess<Scope> grant) {
        return new Receiver(grant.parameters().workspaceId(), grant.parameters().connectionId());
    }

    private static @Nullable Instant instant(ResultSet row, String name) throws SQLException {
        var time = row.getTimestamp(name);
        return time == null ? null : time.toInstant();
    }

    private static List<Work> rows(Receiver receiver, JdbcClient.StatementSpec query) {
        return query.query((row, index) -> {
                    String updated = row.getTimestamp("updated_at").toInstant().toString();
                    String author = row.getString("author");
                    return new Work(
                            receiver,
                            row.getString("id"),
                            row.getString("kind"),
                            row.getLong("native_id"),
                            row.getLong("native_project_id"),
                            row.getString("path_with_namespace"),
                            row.getInt("iid"),
                            row.getLong("row_id"),
                            row.getLong("project_id"),
                            Objects.requireNonNullElse(row.getString("head_sha"), updated),
                            updated,
                            row.getString("title"),
                            Objects.requireNonNullElse(row.getString("description"), ""),
                            author == null
                                    ? Set.of()
                                    : Set.of(new PersonIdentity(row.getLong("server_id"), author, null)),
                            row.getString("state"),
                            instant(row, "created_at"),
                            instant(row, "closed_at"),
                            instant(row, "merged_at"),
                            row.getObject("merged_by_author", Boolean.class),
                            row.getString("base_sha"));
                })
                .list();
    }

    public Optional<Work> one(ItemAccess<Scope> access, String id, boolean files) {
        if (!id.matches("[1-9][0-9]{0,18}")) return Optional.empty();
        return rows(
                        receiver(access),
                        visible(access, files, " AND CAST(i.id AS text)=?").param(id))
                .stream()
                .findFirst();
    }

    public boolean visibleToProjectReaders(ItemAccess<Scope> grant, long project, Address target) {
        // The system grant alone says nothing about who can open the project's issues or files.
        var query = visible(grant, false, """
                AND i.id=? AND r.id=? AND i.kind=?
                AND r.feature_access_read_at BETWEEN now() - make_interval(secs => ?) AND now()
                AND CASE WHEN i.kind='gitlab.work_item' THEN r.issues_access='ENABLED'
                         ELSE r.merge_requests_access='ENABLED' AND r.repository_access='ENABLED' END
                """)
                .params(Long.parseLong(target.item()), project, target.kind(), visibility.maxAgeSeconds());
        return !rows(receiver(grant), query).isEmpty();
    }

    public Optional<Work> byNumber(ItemAccess<Scope> grant, String path, int iid, String kind) {
        return rows(
                        receiver(grant),
                        visible(grant, false, " AND r.path_with_namespace=? AND w.iid=? AND i.kind=?")
                                .params(path, iid, kind))
                .stream()
                .findFirst();
    }

    record Merge(long id, Actor actor) {}

    public Optional<Merge> merge(Receiver receiver, long project, long nativeId, long author) {
        return jdbc.sql(SUBJECTS + """
                AND i.kind='gitlab.merge_request'
                  AND r.server_id=c.server_id AND r.native_id=?
                  AND w.server_id=c.server_id AND w.native_id=?
                  AND a.server_id=c.server_id AND a.native_number=?
                """)
                .params(receiver.workspaceId(), receiver.connectionId(), project, nativeId, author)
                .query((row, index) -> new Merge(
                        row.getLong("id"),
                        switch (row.getString("author_type")) {
                            case "BOT" -> Actor.BOT;
                            case "USER" -> Actor.PERSON;
                            case null, default -> Actor.UNKNOWN;
                        }))
                .optional();
    }

    public Optional<Work> parent(Receiver receiver, long project, long nativeId, String kind, long note, long author) {
        return rows(
                        receiver,
                        jdbc.sql(SUBJECTS + """
                AND r.server_id=c.server_id AND r.native_id=?
                AND w.server_id=c.server_id AND w.native_id=? AND i.kind=? AND EXISTS (
                    SELECT FROM gitlab.note n JOIN public.provider_user writer
                        ON writer.id=n.author_id AND writer.server_id=n.server_id
                    WHERE n.server_id=w.server_id AND n.native_id=? AND writer.native_number=?
                      AND NOT n.authored_text_erased
                      AND NOT public.person_identity_erased(writer.server_id,writer.provider_user_key,'')
                      AND ((i.kind='gitlab.merge_request' AND n.merge_request_id=w.id)
                        OR (i.kind='gitlab.work_item' AND n.issue_id=w.id)))
                """)
                                .params(
                                        receiver.workspaceId(),
                                        receiver.connectionId(),
                                        project,
                                        nativeId,
                                        kind,
                                        note,
                                        author))
                .stream()
                .findFirst();
    }

    public Optional<Work> current(Receiver receiver, long item) {
        return rows(
                        receiver,
                        jdbc.sql(SUBJECTS + " AND i.id=?")
                                .params(receiver.workspaceId(), receiver.connectionId(), item))
                .stream()
                .findFirst();
    }

    public List<Work> list(ItemAccess<Scope> access, int offset, int limit) {
        return rows(
                receiver(access),
                visible(access, false, " ORDER BY i.id LIMIT ? OFFSET ?").params(limit, offset));
    }

    public long count(ItemAccess<Scope> access) {
        return bind(jdbc.sql("SELECT count(*) FROM (" + VISIBLE + ") permitted"), access, false)
                .query(Long.class)
                .single();
    }

    public List<Located> find(List<ItemAccess<Scope>> access, Find find) {
        if (access.isEmpty()) return List.of();
        String matching = VISIBLE + """
                AND i.kind=? AND (
                    i.id IN (SELECT * FROM public.matching_items(?,?,?))
                    OR strpos(lower(r.path_with_namespace || CASE WHEN i.kind='gitlab.merge_request' THEN '!' ELSE '#' END || w.iid || ' ' || w.title),lower(?))>0)
                """;
        String copies = String.join(" UNION ALL ", Collections.nCopies(access.size(), matching));
        var query = jdbc.sql("""
                WITH permitted AS (
                """ + copies + """
                )
                SELECT DISTINCT ON (id) id,kind,connection_id,updated_at
                FROM permitted
                ORDER BY id,acting DESC NULLS LAST,connection_id
                LIMIT ? OFFSET ?
                """);
        String terms = find.filter().strip();
        for (var grant : access) {
            var scope = grant.parameters();
            bind(query, grant, false).params(find.kind(), scope.workspaceId(), scope.connectionId(), terms, terms);
        }
        return query.params(find.page().limit() + 1, find.page().offset())
                .query((row, index) -> new Located(
                        row.getLong("connection_id"),
                        Address.item(row.getString("kind"), row.getString("id"))
                                .at(row.getTimestamp("updated_at").toInstant().toString())))
                .list();
    }

    public UnaryOperator<String> reviewKeys(Work work) {
        // An approval and a reviewer state belong to the same person only within this merge request.
        var key = KeyedHash.function(secrets, REVIEW_KEY).orElseGet(() -> {
            secrets.ensure(REVIEW_KEY, 32);
            return KeyedHash.function(secrets, REVIEW_KEY).orElseThrow();
        });
        String scope = work.receiver().workspaceId() + ":" + work.id() + ":";
        return subject -> key.apply(scope + subject);
    }

    public PartList reviews(Work work) {
        var key = reviewKeys(work);
        var reviews = jdbc.sql("""
                 SELECT v.id AS approval_id,
                        CASE WHEN v.id IS NOT NULL AND v.withdrawn_at IS NULL THEN 'APPROVED'
                             WHEN r.state IS NOT NULL AND r.state <> 'APPROVED' THEN r.state
                             WHEN v.withdrawn_at IS NOT NULL THEN 'UNAPPROVED' END AS state,
                        v.withdrawn_at IS NOT NULL AS dismissed,
                        CASE WHEN v.id IS NOT NULL AND v.withdrawn_at IS NULL THEN v.approved_at
                             ELSE coalesce(r.state_changed_at,v.withdrawn_at) END AS submitted_at,
                        p.reviewers_observed_at AS observed_at,a.server_id,a.native_number,a.type,a.id=p.author_id AS by_author
                 FROM gitlab.merge_request p
                 JOIN (SELECT merge_request_id,user_id FROM gitlab.reviewer
                       UNION SELECT merge_request_id,user_id FROM gitlab.approval) users ON users.merge_request_id=p.id
                 JOIN public.provider_user a ON a.id=users.user_id AND a.server_id=p.server_id
                 LEFT JOIN gitlab.reviewer r ON r.merge_request_id=p.id AND r.user_id=users.user_id
                 LEFT JOIN gitlab.approval v ON v.merge_request_id=p.id AND v.user_id=users.user_id
                 WHERE p.id=? AND p.head_sha=?
                   AND NOT public.person_identity_erased(a.server_id,a.provider_user_key,'')
                 ORDER BY submitted_at NULLS LAST, a.native_number LIMIT 501
                 """)
                .params(work.row(), work.version())
                .query((row, index) -> {
                    var fields = new HashMap<String, String>();
                    var author = new PersonIdentity(row.getLong("server_id"), row.getString("native_number"), null);
                    var state = row.getString("state");
                    if (index < 500 && "APPROVED".equals(state))
                        CapturedReferences.include(DiscussionEntries.Kind.REVIEW_DECISION, row.getLong("approval_id"));
                    if (index < 500 && "REQUESTED_CHANGES".equals(state))
                        CapturedReferences.include(
                                DiscussionEntries.Kind.REVIEW_DECISION, row.getLong("native_number"));
                    if (state != null) fields.put("state", state);
                    var byAuthor = row.getObject("by_author", Boolean.class);
                    if (byAuthor != null) fields.put("byAuthor", byAuthor.toString());
                    if (row.getString("type") != null)
                        fields.put("bot", Boolean.toString("BOT".equals(row.getString("type"))));
                    fields.put("dismissed", Boolean.toString(row.getBoolean("dismissed")));
                    var submitted = instant(row, "submitted_at");
                    var observed = instant(row, "observed_at");
                    if (observed != null) fields.put("observedAt", observed.toString());
                    String member = key.apply(author.subject());
                    // GitLab has no words for an approval. The decision is the field `state`.
                    var part = new ItemContent.Part(PartType.REVIEW, member, member, ItemContent.Format.TEXT, "")
                            .fields(fields);
                    return submitted == null ? part : part.by(author, null, submitted);
                })
                .list();
        // A current snapshot cannot prove that no earlier decision was withdrawn or deleted.
        return new PartList(reviews.stream().limit(500).toList(), Optional.of(Gap.INCOMPLETE))
                .digested(Address.item(work.kind(), work.id()));
    }

    record Times(@Nullable Instant createdAt, @Nullable Instant resolvedAt, boolean onCode) {}

    public Map<String, Times> times(Work work) {
        var query = ItemKind.GITLAB_MERGE_REQUEST.equals(work.kind()) ? jdbc.sql("""
                SELECT 'note:' || c.native_id AS member,c.created_at,t.resolved_at,
                       c.new_path IS NOT NULL OR c.old_path IS NOT NULL AS on_code
                FROM gitlab.note c JOIN gitlab.discussion t ON t.id=c.discussion_id
                JOIN active_connection a ON a.server_id=c.server_id AND a.workspace_id=:workspace
                  AND a.connection_id=:connection AND a.kind='GITLAB'
                WHERE c.merge_request_id=:row AND t.merge_request_id=:row
                """) : jdbc.sql("""
                SELECT 'note:' || c.native_id AS member,c.created_at,t.resolved_at,
                       c.new_path IS NOT NULL OR c.old_path IS NOT NULL AS on_code
                FROM gitlab.note c JOIN gitlab.discussion t ON t.id=c.discussion_id
                JOIN active_connection a ON a.server_id=c.server_id AND a.workspace_id=:workspace
                  AND a.connection_id=:connection AND a.kind='GITLAB'
                WHERE c.issue_id=:row AND t.issue_id=c.issue_id
                """);
        return query
                .param("workspace", work.receiver().workspaceId())
                .param("connection", work.receiver().connectionId())
                .param("row", work.row())
                .query((row, index) -> Map.entry(
                        row.getString("member"),
                        new Times(instant(row, "created_at"), instant(row, "resolved_at"), row.getBoolean("on_code"))))
                .list()
                .stream()
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }
}
