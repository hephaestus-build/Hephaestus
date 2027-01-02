package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Find;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Located;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads.ItemAccess;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation.Actor;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartList;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.DiscussionEntries;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PublicRepositoryVisibility;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryKey;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.context.evidence.capture.CapturedReferences;
import de.tum.cit.aet.hephaestus.context.integrations.git.queries.GitChanges;
import de.tum.cit.aet.hephaestus.context.integrations.git.queries.GitMergeHistory;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabWorkRequests.Subject;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.security.KeyedHash;
import de.tum.cit.aet.hephaestus.platform.security.StoredSystemSecrets;
import java.net.URI;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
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
class GitLabSelection implements AccessRule<GitLabScope> {
    private static final String REVIEW_KEY = "gitlab-review-member";

    private final RepositoryReadAccess access;
    private final JdbcClient jdbc;
    private final GitMergeHistory history;
    private final PublicRepositoryVisibility visibility;
    private final StoredSystemSecrets secrets;

    @Override
    public GitLabScope decide(Reader reader, Request request) {
        boolean system = reader.accountId() == 0;
        if (system && !Set.of("WORK", "SHARED", "REVIEW").contains(request.purpose()))
            throw new SecurityException("No GitLab reader");
        return new GitLabScope(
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
            List<ItemContent.Person> others,
            @Nullable Boolean draft,
            @Nullable String base) {
        Address address() {
            return Address.item(kind, id).at(updated);
        }

        Subject subject() {
            return new Subject(projectId, iid, ItemKind.GITLAB_MERGE_REQUEST.equals(kind));
        }

        /** Null if the work did not merge, or if one of the two people is not known. */
        @Nullable
        Boolean mergedByAuthor() {
            if (writers.isEmpty()) return null;
            return others.stream()
                    .filter(person -> person.role().equals(ItemContent.Person.MERGED_BY))
                    .findFirst()
                    .map(person -> writers.contains(person.identity()))
                    .orElse(null);
        }

        /** The author and each person who did something to the work. A person who is not known is absent. */
        List<ItemContent.Person> people() {
            var people = new ArrayList<ItemContent.Person>();
            for (var author : writers) people.add(new ItemContent.Person(ItemContent.Person.AUTHOR, author, null));
            people.addAll(others);
            return people;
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
                   upper(w.state) AS state, w.created_at, w.closed_at, w.merged_at,w.draft,w.base_sha,
                   a.native_number AS author, a.type AS author_type, a.provider_user_key AS author_key,
                   c.connection_id, actor.connection_id=c.connection_id AS acting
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
                       state,created_at,closed_at,merged_at,draft,base_sha,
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

    /**
     * Who did something to the work of row {@code s}, each as role and number. GitLab asks a reviewer again by setting
     * the state back while an approval stays, so one person can be an approver and a requested reviewer.
     */
    private static final String PEOPLE = """
            ARRAY(SELECT done.role || ':' || person.native_number
                FROM (
                    SELECT 'merged_by' AS role,merge_user_id AS user_id FROM gitlab.merge_request
                    WHERE id=s.row_id AND merged_at IS NOT NULL
                    UNION SELECT 'closed_by',closed_by_id FROM gitlab.merge_request
                    WHERE id=s.row_id AND state='closed' AND closed_at IS NOT NULL
                    UNION SELECT 'closed_by',closed_by_id FROM gitlab.issue
                    WHERE id=s.row_id AND state='closed' AND closed_at IS NOT NULL
                    UNION SELECT 'assignee',user_id FROM gitlab.merge_request_assignee WHERE merge_request_id=s.row_id
                    UNION SELECT 'assignee',user_id FROM gitlab.issue_assignee WHERE issue_id=s.row_id
                    UNION SELECT 'requested_reviewer',r.user_id FROM gitlab.reviewer r
                    WHERE r.merge_request_id=s.row_id AND CASE
                        WHEN r.state IS NULL THEN NOT EXISTS (
                            SELECT FROM gitlab.approval v WHERE v.merge_request_id=r.merge_request_id
                              AND v.user_id=r.user_id AND v.withdrawn_at IS NULL)
                        ELSE r.state NOT IN ('APPROVED','REQUESTED_CHANGES','REVIEWED') END
                    UNION SELECT 'reviewer',user_id FROM gitlab.reviewer
                    WHERE merge_request_id=s.row_id AND state IN ('APPROVED','REQUESTED_CHANGES','REVIEWED')
                    UNION SELECT 'reviewer',user_id FROM gitlab.approval WHERE merge_request_id=s.row_id
                    UNION SELECT 'approver',user_id FROM gitlab.reviewer
                    WHERE merge_request_id=s.row_id AND state='APPROVED'
                    UNION SELECT 'approver',user_id FROM gitlab.approval
                    WHERE merge_request_id=s.row_id AND withdrawn_at IS NULL
                ) done
                JOIN public.provider_user person ON person.id=done.user_id AND person.server_id=s.server_id
                    AND NOT public.person_identity_erased(person.server_id,person.provider_user_key,'')
                ORDER BY done.role,person.native_number) AS people
            """;

    private static String withPeople(String subjects) {
        return "SELECT s.*," + PEOPLE + " FROM (" + subjects + ") s";
    }

    private JdbcClient.StatementSpec visible(ItemAccess<GitLabScope> grant, boolean files, String filter) {
        return bind(jdbc.sql(withPeople(VISIBLE + filter)), grant, files);
    }

    private static JdbcClient.StatementSpec bind(
            JdbcClient.StatementSpec query, ItemAccess<GitLabScope> grant, boolean files) {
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

    private static Receiver receiver(ItemAccess<GitLabScope> grant) {
        return new Receiver(grant.parameters().workspaceId(), grant.parameters().connectionId());
    }

    // A later read can supply the draft flag, or the people of the work, without changing the provider's timestamp.
    private static String fieldsVersion(ResultSet row) throws SQLException {
        var version =
                new StringBuilder(row.getTimestamp("updated_at").toInstant().toString());
        if (ItemKind.GITLAB_MERGE_REQUEST.equals(row.getString("kind")))
            version.append('/').append(Objects.toString(row.getObject("draft", Boolean.class), "?"));
        var people = people(row);
        if (people.length > 0) {
            var digest = new CanonicalDigest();
            for (var person : people) digest.add(person);
            version.append('/').append(digest.hex());
        }
        return version.toString();
    }

    private static String[] people(ResultSet row) throws SQLException {
        return (String[]) row.getArray("people").getArray();
    }

    private static List<ItemContent.Person> others(ResultSet row) throws SQLException {
        var others = new ArrayList<ItemContent.Person>();
        for (var person : people(row)) {
            int end = person.indexOf(':');
            var identity = new PersonIdentity(row.getLong("server_id"), person.substring(end + 1), null);
            others.add(new ItemContent.Person(person.substring(0, end), identity, null));
        }
        return others;
    }

    private static @Nullable PersonIdentity person(ResultSet row, String name) throws SQLException {
        var id = row.getString(name);
        return id == null ? null : new PersonIdentity(row.getLong("server_id"), id, null);
    }

    private static @Nullable Instant instant(ResultSet row, String name) throws SQLException {
        var time = row.getTimestamp(name);
        return time == null ? null : time.toInstant();
    }

    private static List<Work> rows(Receiver receiver, JdbcClient.StatementSpec query) {
        return query.query((row, index) -> {
                    String updated = row.getTimestamp("updated_at").toInstant().toString();
                    var author = person(row, "author");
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
                            fieldsVersion(row),
                            row.getString("title"),
                            Objects.requireNonNullElse(row.getString("description"), ""),
                            author == null ? Set.of() : Set.of(author),
                            row.getString("state"),
                            instant(row, "created_at"),
                            instant(row, "closed_at"),
                            instant(row, "merged_at"),
                            others(row),
                            row.getObject("draft", Boolean.class),
                            row.getString("base_sha"));
                })
                .list();
    }

    public Optional<Work> one(ItemAccess<GitLabScope> access, String id, boolean files) {
        if (!id.matches("[1-9][0-9]{0,18}")) return Optional.empty();
        return rows(
                        receiver(access),
                        visible(access, files, " AND CAST(i.id AS text)=?").param(id))
                .stream()
                .findFirst();
    }

    public boolean visibleToProjectReaders(ItemAccess<GitLabScope> grant, long project, Address target) {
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

    /**
     * What each reader of the project can open, by the rule of {@link #visibleToProjectReaders}. The facts of a project
     * never use its issues. A setting that is not known or is for members only opens nothing.
     */
    public Set<Feature> openToProjectReaders(Receiver receiver, long project) {
        boolean open = jdbc.sql("""
                SELECT EXISTS(SELECT FROM gitlab.project r
                    JOIN active_connection active ON active.server_id=r.server_id AND active.kind='GITLAB'
                    WHERE active.workspace_id=? AND active.connection_id=? AND r.id=?
                      AND r.feature_access_read_at BETWEEN now() - make_interval(secs => ?) AND now()
                      AND r.merge_requests_access='ENABLED' AND r.repository_access='ENABLED')
                """)
                .params(receiver.workspaceId(), receiver.connectionId(), project, visibility.maxAgeSeconds())
                .query(Boolean.class)
                .single();
        return open ? Set.of(Feature.CHANGES, Feature.FILES) : Set.of();
    }

    public Optional<Work> byNumber(ItemAccess<GitLabScope> grant, String path, int iid, String kind) {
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
                        jdbc.sql(withPeople(SUBJECTS + """
                AND r.server_id=c.server_id AND r.native_id=?
                AND w.server_id=c.server_id AND w.native_id=? AND i.kind=? AND EXISTS (
                    SELECT FROM gitlab.note n JOIN public.provider_user writer
                        ON writer.id=n.author_id AND writer.server_id=n.server_id
                    WHERE n.server_id=w.server_id AND n.native_id=? AND writer.native_number=?
                      AND NOT n.authored_text_erased
                      AND NOT public.person_identity_erased(writer.server_id,writer.provider_user_key,'')
                      AND ((i.kind='gitlab.merge_request' AND n.merge_request_id=w.id)
                        OR (i.kind='gitlab.work_item' AND n.issue_id=w.id)))
                """))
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
                        jdbc.sql(withPeople(SUBJECTS + " AND i.id=?"))
                                .params(receiver.workspaceId(), receiver.connectionId(), item))
                .stream()
                .findFirst();
    }

    public List<Work> list(ItemAccess<GitLabScope> access, int offset, int limit) {
        return rows(
                receiver(access),
                visible(access, false, " ORDER BY i.id LIMIT ? OFFSET ?").params(limit, offset));
    }

    /** The item of a project, with its row and its path. */
    record Root(String id, long projectId, String path) {}

    private static final String ROOT = """
            SELECT r.id,r.path_with_namespace
            FROM item root JOIN item_connection c ON c.workspace_id=root.workspace_id AND c.item_id=root.id
                AND c.parent_item_id IS NULL
            JOIN active_connection active ON active.workspace_id=c.workspace_id
                AND active.connection_id=c.connection_id AND active.server_id=root.server_id AND active.kind='GITLAB'
            JOIN gitlab.project r ON r.server_id=root.server_id AND r.native_id=root.native_number
            JOIN gitlab.connected_project selected ON selected.workspace_id=c.workspace_id
                AND selected.connection_id=c.connection_id AND selected.server_id=r.server_id
                AND selected.native_id=r.native_id AND selected.path_with_namespace=r.path_with_namespace
            WHERE root.workspace_id=? AND c.connection_id=? AND root.kind='gitlab.project'
                AND root.removed_at IS NULL
                AND (? OR root.id=ANY(?))
                AND (? OR r.id=ANY(?) OR r.id=ANY(?))
                AND CAST(root.id AS text)=?
            """;

    /** The project itself, for a reader of its issues or of its merge requests. */
    public Optional<Root> root(ItemAccess<GitLabScope> grant, String id) {
        if (!id.matches("[1-9][0-9]{0,18}")) return Optional.empty();
        return bind(jdbc.sql(ROOT), grant, false)
                .param(id)
                .query((row, index) -> new Root(id, row.getLong(1), row.getString(2)))
                .list()
                .stream()
                .findFirst();
    }

    /** There is no proof of a whole 90-day history. A single known author does not prove there is only one. */
    public Map<String, String> repositoryFacts(ItemAccess<GitLabScope> grant, long rootItemId, Set<Feature> allowed) {
        if (!allowed.contains(Feature.CHANGES)) return Map.of();
        var query = jdbc.sql("""
                WITH recent AS (
                """ + VISIBLE + """
                    AND c.parent_item_id=? AND i.kind='gitlab.merge_request'
                    AND w.created_at BETWEEN CURRENT_TIMESTAMP - INTERVAL '90 days' AND CURRENT_TIMESTAMP
                )
                SELECT count(DISTINCT link.account_id) >= 2
                FROM recent v
                JOIN public.standing_link_view link ON v.author_type='USER'
                    AND link.server_id=v.server_id AND link.provider_team_id=''
                    AND link.provider_user_key=v.author_key
                """);
        var fields = new HashMap<String, String>();
        if (bind(query, grant, false).param(rootItemId).query(Boolean.class).single()) {
            fields.put("severalChangeAuthors", "true");
        }
        if (!allowed.contains(Feature.FILES)) return Map.copyOf(fields);
        var merged = jdbc.sql("""
                WITH visible AS (
                """ + VISIBLE + """
                    AND c.parent_item_id=? AND i.kind='gitlab.merge_request'
                    AND w.merged_at IS NOT NULL AND w.base_sha IS NOT NULL AND w.head_sha IS NOT NULL
                )
                SELECT v.project_id,v.base_sha,v.head_sha,p.merge_commit_sha,p.target_branch AS target
                FROM visible v JOIN gitlab.merge_request p ON p.id=v.row_id AND p.server_id=v.server_id
                ORDER BY v.merged_at DESC, v.id DESC
                """);
        var counts = bind(merged, grant, true).param(rootItemId).query(row -> {
            return history.counts(() -> row.next()
                    ? new GitMergeHistory.Merge(
                            new RepositoryKey(grant.parameters().workspaceId(), row.getLong("project_id")),
                            row.getString("base_sha"),
                            row.getString("head_sha"),
                            row.getString("merge_commit_sha"),
                            row.getString("target"))
                    : null);
        });
        fields.putAll(counts);
        return Map.copyOf(fields);
    }

    public long count(ItemAccess<GitLabScope> access) {
        return bind(jdbc.sql("SELECT count(*) FROM (" + VISIBLE + ") permitted"), access, false)
                .query(Long.class)
                .single();
    }

    public List<Located> find(List<ItemAccess<GitLabScope>> access, Find find) {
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
                """ + withPeople("""
                SELECT DISTINCT ON (id) id,kind,connection_id,updated_at,draft,row_id,server_id
                FROM permitted
                ORDER BY id,acting DESC NULLS LAST,connection_id
                LIMIT ? OFFSET ?
                """) + " ORDER BY s.id");
        String terms = find.filter().strip();
        for (var grant : access) {
            var scope = grant.parameters();
            bind(query, grant, false).params(find.kind(), scope.workspaceId(), scope.connectionId(), terms, terms);
        }
        return query.params(find.page().limit() + 1, find.page().offset())
                .query((row, index) -> new Located(
                        row.getLong("connection_id"),
                        Address.item(row.getString("kind"), row.getString("id")).at(fieldsVersion(row))))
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

    /**
     * The decisions of the reviewers of a merge request. GitLab gives the current state of a reviewer and the
     * current approvals, not what came before them, so the list always has a gap.
     */
    public PartList reviews(Work work) {
        var key = reviewKeys(work);
        var receiver = work.receiver();
        boolean whole = jdbc.sql("""
                SELECT p.reviews_read_whole FROM gitlab.merge_request p
                JOIN active_connection active ON active.server_id=p.server_id AND active.kind='GITLAB'
                WHERE active.workspace_id=? AND active.connection_id=? AND p.id=? AND p.head_sha=?
                """)
                .params(receiver.workspaceId(), receiver.connectionId(), work.row(), work.version())
                .query(Boolean.class)
                .optional()
                .orElse(false);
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
                 JOIN active_connection active ON active.server_id=p.server_id AND active.kind='GITLAB'
                 JOIN (SELECT merge_request_id,user_id FROM gitlab.reviewer
                       UNION SELECT merge_request_id,user_id FROM gitlab.approval) users ON users.merge_request_id=p.id
                 JOIN public.provider_user a ON a.id=users.user_id AND a.server_id=p.server_id
                 LEFT JOIN gitlab.reviewer r ON r.merge_request_id=p.id AND r.user_id=users.user_id
                 LEFT JOIN gitlab.approval v ON v.merge_request_id=p.id AND v.user_id=users.user_id
                 WHERE active.workspace_id=? AND active.connection_id=? AND p.id=? AND p.head_sha=?
                   AND NOT public.person_identity_erased(a.server_id,a.provider_user_key,'')
                 ORDER BY submitted_at NULLS LAST, a.native_number LIMIT 501
                 """)
                .params(receiver.workspaceId(), receiver.connectionId(), work.row(), work.version())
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
                    return part.by(author, null, submitted);
                })
                .list();
        String earlier = "decisions from before the current ones, such as an approval that was withdrawn or reset";
        return PartList.lacking(
                        reviews.stream().limit(500).toList(),
                        reviews.size() > 500
                                ? "decisions after the first 500"
                                : whole ? earlier : "current decisions, and " + earlier)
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
