package de.tum.cit.aet.hephaestus.work.integrations.github;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.connections.integrations.AccessRule;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Find;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Located;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemReads.ItemAccess;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubRequests.Conversation;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.ItemMembers;
import de.tum.cit.aet.hephaestus.work.ItemMembers.Member;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Source;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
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
class GitHubSelection implements AccessRule<GitHubSelection.Scope> {
    private final RepositoryReadAccess access;
    private final JdbcClient jdbc;

    record Scope(long workspaceId, long connectionId, boolean system, Map<Source, Set<Feature>> features)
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
            throw new SecurityException("No GitHub reader");
        return new Scope(
                reader.workspaceId(),
                reader.connectionId(),
                system,
                system ? Map.of() : access.features(reader.workspaceId(), reader.accountId()));
    }

    record Work(
            Receiver receiver,
            String id,
            String kind,
            String node,
            String repository,
            int number,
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
            return new Address(kind, id, "description", Optional.empty(), Optional.of(updated));
        }

        GitHubChanges.Pull pull(String sha) {
            return new GitHubChanges.Pull(
                    receiver, new Conversation(repository, number, true, Optional.empty()), node, sha, writers);
        }

        @Override
        public String toString() {
            return kind + " " + id;
        }
    }

    private static final String VISIBLE = GitHubSubjects.SUBJECTS + """
            AND (? OR i.id=ANY(?))
            AND (? OR (i.kind='github.issue' AND r.id=ANY(?))
                   OR (i.kind='github.pull_request' AND r.id=ANY(?)))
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

    private static @Nullable Instant instant(ResultSet row, String name) throws SQLException {
        var time = row.getTimestamp(name);
        return time == null ? null : time.toInstant();
    }

    private static List<Work> rows(Scope scope, JdbcClient.StatementSpec query) {
        return rows(new Receiver(scope.workspaceId(), scope.connectionId()), query);
    }

    // Only for a verified message on the selected installation. A reader still needs its own grant.
    Optional<Work> delivered(Receiver receiver, GitHubSubjects.Subject item) {
        var query = jdbc.sql(GitHubSubjects.SUBJECTS
                        + " AND i.id=? AND w.node_id=? AND i.acting_connection_id=c.connection_id")
                .params(receiver.workspaceId(), receiver.connectionId(), item.itemId(), item.nodeId());
        return rows(receiver, query).stream().findFirst();
    }

    private static List<Work> rows(Receiver receiver, JdbcClient.StatementSpec query) {
        return query.query((row, index) -> {
                    String updated = row.getTimestamp("updated_at").toInstant().toString();
                    String author = row.getString("author");
                    return new Work(
                            receiver,
                            row.getString("id"),
                            row.getString("kind"),
                            row.getString("node_id"),
                            row.getString("name_with_owner"),
                            row.getInt("number"),
                            row.getLong("row_id"),
                            row.getLong("repository_id"),
                            Objects.requireNonNullElse(row.getString("head_sha"), updated),
                            updated,
                            row.getString("title"),
                            Objects.requireNonNullElse(row.getString("body"), ""),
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

    Optional<Work> one(ItemAccess<Scope> access, String id, boolean files) {
        if (!id.matches("[1-9][0-9]{0,18}")) return Optional.empty();
        return rows(
                        access.parameters(),
                        visible(access, files, " AND CAST(i.id AS text)=?").param(id))
                .stream()
                .findFirst();
    }

    List<Work> list(ItemAccess<Scope> access, int offset, int limit) {
        return rows(
                access.parameters(),
                visible(access, false, " ORDER BY i.id LIMIT ? OFFSET ?").params(limit, offset));
    }

    long count(ItemAccess<Scope> access) {
        return bind(jdbc.sql("SELECT count(*) FROM (" + VISIBLE + ") permitted"), access, false)
                .query(Long.class)
                .single();
    }

    List<Located> find(List<ItemAccess<Scope>> access, Find find) {
        if (access.isEmpty()) return List.of();
        String copies = String.join(" UNION ALL ", Collections.nCopies(access.size(), VISIBLE));
        var query = jdbc.sql("""
                WITH permitted AS (
                """ + copies + """
                ), chosen AS (
                    SELECT DISTINCT ON (id) id,kind,connection_id,updated_at,name_with_owner,number,title
                    FROM permitted
                    ORDER BY id,acting DESC NULLS LAST,connection_id
                )
                SELECT id,kind,connection_id,updated_at FROM chosen
                WHERE kind=? AND strpos(lower(name_with_owner || '#' || number || ' ' || title),lower(?))>0
                ORDER BY id LIMIT ? OFFSET ?
                """);
        for (var grant : access) bind(query, grant, false);
        return query.params(
                        find.kind(),
                        find.filter().strip(),
                        find.page().limit() + 1,
                        find.page().offset())
                .query((row, index) -> new Located(
                        row.getLong("connection_id"),
                        new Address(
                                row.getString("kind"),
                                row.getString("id"),
                                "description",
                                Optional.empty(),
                                Optional.of(row.getTimestamp("updated_at")
                                        .toInstant()
                                        .toString())),
                        Optional.empty()))
                .list();
    }

    List<Work> mentions(ItemAccess<Scope> access, Work source, Set<String> keys, int offset, int limit) {
        if (keys.isEmpty()) return List.of();
        return rows(
                access.parameters(),
                visible(access, false, """
                AND i.id<>? AND (lower(r.name_with_owner) || '#' || w.number)=ANY(?)
                ORDER BY i.id LIMIT ? OFFSET ?
                """)
                        .params(Long.parseLong(source.id()), new SqlArrayValue("text", keys.toArray()), limit, offset));
    }

    List<Work> follow(ItemAccess<Scope> access, Work source, int offset, int limit) {
        boolean incoming = ItemKind.GITHUB_ISSUE.equals(source.kind());
        String linked = incoming
                ? " AND i.kind='github.pull_request' AND w.id IN (SELECT pull_request_id FROM github.pull_request_closing_issue WHERE issue_id=?)"
                : " AND i.kind='github.issue' AND w.id IN (SELECT issue_id FROM github.pull_request_closing_issue WHERE pull_request_id=?)";
        return rows(
                access.parameters(),
                visible(access, false, linked + " ORDER BY i.id LIMIT ? OFFSET ?")
                        .params(source.row(), limit, offset));
    }

    ItemMembers reviews(Work work) {
        var reviews = jdbc.sql("""
                 SELECT v.native_id AS member, v.state, v.is_dismissed AS dismissed, v.submitted_at,
                        v.body,v.commit_id AS sha,p.reviewers_observed_at AS observed_at,
                        a.provider_id,a.native_id,a.type,a.id=p.author_id AS by_author
                 FROM github.pull_request p JOIN github.review v ON v.pull_request_id=p.id
                     AND v.provider_id=p.provider_id
                 JOIN public."user" a ON a.id=v.author_id AND a.provider_id=p.provider_id
                 WHERE p.id=? AND p.head_sha=? AND v.state<>'PENDING' AND NOT v.authored_text_erased
                    AND NOT public.person_identity_erased(a.provider_id,CAST(a.native_id AS text),'')
                 ORDER BY v.submitted_at NULLS LAST, v.native_id LIMIT 501
                 """)
                .params(work.row(), work.version())
                .query((row, index) -> {
                    var fields = new ArrayList<ItemContent.Part>();
                    var author = new PersonIdentity(row.getLong("provider_id"), row.getString("native_id"), null);
                    Member.field(fields, "state", row.getString("state"));
                    Member.field(fields, "author", author.subject());
                    Member.field(fields, "byAuthor", row.getObject("by_author", Boolean.class));
                    if (row.getString("type") != null) Member.field(fields, "bot", "BOT".equals(row.getString("type")));
                    Member.field(fields, "dismissed", row.getBoolean("dismissed"));
                    var submitted = instant(row, "submitted_at");
                    Member.field(fields, "submittedAt", submitted);
                    Member.field(fields, "observedAt", instant(row, "observed_at"));
                    Member.field(fields, "sha", row.getString("sha"));
                    Member.field(fields, "body", row.getString("body"));
                    return new Member(row.getString("member"), fields, Set.of(author)).authored(author, submitted);
                })
                .list();
        // A current snapshot cannot prove that no earlier decision was withdrawn or deleted.
        return new ItemMembers(reviews.stream().limit(500).toList(), Optional.of(Gap.INCOMPLETE));
    }

    record Times(@Nullable Instant createdAt, @Nullable Instant resolvedAt) {}

    Map<String, Times> times(Work work) {
        var query = ItemKind.GITHUB_PULL_REQUEST.equals(work.kind())
                ? jdbc.sql("""
                SELECT 'issue:' || c.native_id AS member,c.created_at,NULL AS resolved_at
                FROM github.comment c
                JOIN active_connection a ON a.provider_id=c.provider_id AND a.workspace_id=:workspace
                  AND a.connection_id=:connection AND a.kind='GITHUB'
                WHERE c.pull_request_id=:row AND NOT c.authored_text_erased
                UNION ALL
                SELECT 'review:' || c.native_id,c.created_at,t.resolved_at
                FROM github.review_comment c JOIN github.review_thread t ON t.id=c.thread_id
                  AND t.pull_request_id=c.pull_request_id
                JOIN active_connection a ON a.provider_id=c.provider_id AND a.workspace_id=:workspace
                  AND a.connection_id=:connection AND a.kind='GITHUB'
                WHERE c.pull_request_id=:row AND NOT c.authored_text_erased
                """)
                : jdbc.sql("""
                SELECT 'issue:' || c.native_id AS member,c.created_at,NULL::timestamptz AS resolved_at
                FROM github.comment c
                JOIN active_connection a ON a.provider_id=c.provider_id AND a.workspace_id=:workspace
                  AND a.connection_id=:connection AND a.kind='GITHUB'
                WHERE c.issue_id=:row AND NOT c.authored_text_erased
                """);
        return query
                .param("workspace", work.receiver().workspaceId())
                .param("connection", work.receiver().connectionId())
                .param("row", work.row())
                .query((row, index) -> Map.entry(
                        row.getString("member"), new Times(instant(row, "created_at"), instant(row, "resolved_at"))))
                .list()
                .stream()
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }
}
