package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Find;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Located;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads.ItemAccess;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemMembers;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemMembers.Member;
import de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm.git.GitChanges;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.HeadCheckRuns;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.DiscussionEntries;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess.Source;
import de.tum.cit.aet.hephaestus.context.evidence.capture.CapturedReferences;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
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
    private final PullRequestRepository pulls;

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

        GitChanges.Change change() {
            return new GitChanges.Change(
                    receiver, IntegrationKind.GITHUB, repositoryId, repository, number, base, version, writers);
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
        return permitted(query.params(scope.workspaceId(), scope.connectionId()), grant)
                .params(
                        scope.system(),
                        scope.repositories(Feature.ISSUES),
                        scope.repositories(files ? Feature.FILES : Feature.CHANGES));
    }

    private static JdbcClient.StatementSpec permitted(JdbcClient.StatementSpec query, ItemAccess<Scope> grant) {
        return query.params(
                grant.permitted().isEmpty(),
                new SqlArrayValue(
                        "bigint",
                        grant.permitted().orElse(Set.of()).stream()
                                .map(Long::valueOf)
                                .toArray()));
    }

    private static @Nullable Instant instant(ResultSet row, String name) throws SQLException {
        var time = row.getTimestamp(name);
        return time == null ? null : time.toInstant();
    }

    private static List<Work> rows(Scope scope, JdbcClient.StatementSpec query) {
        return rows(new Receiver(scope.workspaceId(), scope.connectionId()), query);
    }

    // Only for a verified message on the selected installation. A reader still needs its own grant.
    public Optional<Work> delivered(Receiver receiver, GitHubSubjects.Subject item) {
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

    public Optional<Work> one(ItemAccess<Scope> access, String id, boolean files) {
        if (!id.matches("[1-9][0-9]{0,18}")) return Optional.empty();
        return rows(
                        access.parameters(),
                        visible(access, files, " AND CAST(i.id AS text)=?").param(id))
                .stream()
                .findFirst();
    }

    public List<Work> list(ItemAccess<Scope> access, int offset, int limit) {
        return rows(
                access.parameters(),
                visible(access, false, " ORDER BY i.id LIMIT ? OFFSET ?").params(limit, offset));
    }

    public long count(ItemAccess<Scope> access) {
        return bind(jdbc.sql("SELECT count(*) FROM (" + VISIBLE + ") permitted"), access, false)
                .query(Long.class)
                .single();
    }

    public List<Located> find(List<ItemAccess<Scope>> access, Find find) {
        if (access.isEmpty()) return List.of();
        if (ItemKind.GITHUB_PULL_REQUEST_REVIEW.equals(find.kind())) return findReviews(access, find);
        String matching = VISIBLE + """
                AND i.kind=? AND (
                    i.id IN (SELECT * FROM public.matching_items(?,?,?))
                    OR strpos(lower(r.name_with_owner || '#' || w.number || ' ' || w.title),lower(?))>0)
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

    public Optional<ItemMembers> checks(Work work) {
        var receiver = work.receiver();
        return pulls.findForChecks(
                        receiver.workspaceId(),
                        receiver.connectionId(),
                        Long.parseLong(work.id()),
                        work.row(),
                        work.version())
                .map(pull -> checks(
                        pull,
                        pulls.findHeadCheckRuns(Objects.requireNonNull(pull.getId()))
                                .orElse(null)));
    }

    static ItemMembers checks(PullRequest pull, @Nullable HeadCheckRuns runs) {
        String head = Objects.requireNonNull(pull.getHeadRefOid());
        if (runs != null && !head.equals(runs.sha())) runs = null;
        var fields = new ArrayList<ItemContent.Part>();
        Member.field(fields, "sha", head);
        Member.field(fields, "mergeStateStatus", pull.getMergeStateStatus());
        if (head.equals(pull.getHeadCheckSha())) {
            Member.field(fields, "state", pull.getHeadCheckState());
            Member.field(fields, "observedAt", pull.getHeadCheckObservedAt());
        }
        var entries = new ArrayList<Member>();
        if (runs != null) {
            Member.field(fields, "runsObservedAt", runs.observedAt());
            Member.field(fields, "limitation", runs.limitation());
        }
        entries.add(new Member("head", fields, Set.of()));
        if (runs == null) return new ItemMembers(entries, Optional.of(Gap.INCOMPLETE));
        var seen = new HashSet<String>();
        boolean incomplete = !runs.complete();
        for (var run : runs.runs()) {
            var occurrence = run.occurrence();
            if (occurrence == null || occurrence.nodeId().isBlank() || !seen.add(occurrence.nodeId())) {
                incomplete = true;
                continue;
            }
            var parts = new ArrayList<ItemContent.Part>();
            Member.field(parts, "sha", head);
            Member.field(parts, "kind", occurrence.kind());
            Member.field(parts, "name", run.name());
            Member.field(parts, "appId", occurrence.appId());
            Member.field(parts, "app", run.group());
            Member.field(parts, "status", occurrence.status());
            Member.field(parts, "conclusion", occurrence.conclusion());
            Member.field(parts, "startedAt", run.startedAt());
            Member.field(parts, "finishedAt", run.finishedAt());
            Member.field(parts, "url", run.url());
            entries.add(new Member(occurrence.nodeId(), parts, Set.of()));
        }
        return new ItemMembers(entries, incomplete ? Optional.of(Gap.INCOMPLETE) : Optional.empty());
    }

    public ItemMembers reviews(Work work) {
        var reviews = jdbc.sql("""
                 SELECT p.number, v.native_id AS member, v.state, v.is_dismissed AS dismissed, v.submitted_at,
                        v.body,v.commit_id AS sha,p.reviewers_observed_at AS observed_at,
                        a.server_id,a.native_number,a.type,a.id=p.author_id AS by_author
                 FROM github.pull_request p JOIN github.review v ON v.pull_request_id=p.id
                     AND v.server_id=p.server_id
                 JOIN active_connection active ON active.server_id=p.server_id AND active.kind='GITHUB'
                 JOIN public.provider_user a ON a.id=v.author_id AND a.server_id=p.server_id
                 WHERE active.workspace_id=? AND active.connection_id=? AND p.id=? AND p.head_sha=?
                    AND p.deleted_at IS NULL AND NOT p.authored_text_erased
                    AND v.submitted_at IS NOT NULL AND v.state<>'PENDING' AND NOT v.authored_text_erased
                    AND NOT public.person_identity_erased(a.server_id,a.provider_user_key,'')
                 ORDER BY v.submitted_at, v.native_id LIMIT 501
                 """)
                .params(work.receiver().workspaceId(), work.receiver().connectionId(), work.row(), work.version())
                .query((row, index) -> {
                    if (index < 500)
                        CapturedReferences.include(DiscussionEntries.Kind.REVIEW_DECISION, row.getLong("member"));
                    return decision(row);
                })
                .list();
        // A current snapshot cannot prove that no earlier decision was withdrawn or deleted.
        return new ItemMembers(reviews.stream().limit(500).toList(), Optional.of(Gap.INCOMPLETE));
    }

    private static Member decision(ResultSet row) throws SQLException {
        var fields = new ArrayList<ItemContent.Part>();
        var author = new PersonIdentity(row.getLong("server_id"), row.getString("native_number"), null);
        Member.field(fields, "pullRequest", row.getInt("number"));
        Member.field(fields, "state", row.getString("state"));
        Member.field(fields, "byAuthor", row.getObject("by_author", Boolean.class));
        if (row.getString("type") != null) Member.field(fields, "bot", "BOT".equals(row.getString("type")));
        Member.field(fields, "dismissed", row.getBoolean("dismissed"));
        var submitted = instant(row, "submitted_at");
        Member.field(fields, "submittedAt", submitted);
        Member.field(fields, "observedAt", instant(row, "observed_at"));
        Member.field(fields, "sha", row.getString("sha"));
        Member.field(fields, "body", row.getString("body"));
        return new Member(row.getString("member"), fields, Set.of(author)).authored(author, submitted);
    }

    record Submission(
            long connection,
            long repositoryId,
            String repository,
            int number,
            String item,
            String parent,
            @Nullable String commit,
            Member review) {
        ItemMembers decision() {
            CapturedReferences.include(DiscussionEntries.Kind.REVIEW_DECISION, Long.parseLong(review.key()));
            return new ItemMembers(List.of(review), Optional.empty());
        }

        Address address() {
            var digest = new CanonicalDigest().add(item).add(review.key());
            for (var field : review.fields()) {
                digest.add(field.place()).add(field.content());
                var byline = field.byline();
                digest.addNullable(byline == null ? null : byline.version());
            }
            return new Address(
                    ItemKind.GITHUB_PULL_REQUEST_REVIEW,
                    item,
                    "description",
                    Optional.empty(),
                    Optional.of(digest.hex()));
        }

        ItemContent content() {
            CapturedReferences.include(DiscussionEntries.Kind.REVIEW_DECISION, Long.parseLong(review.key()));
            return new ItemContent(item, address().version().orElseThrow(), review.fields());
        }
    }

    // The grant names the submission. Its pull request and repository must still belong to this same connection.
    private static final String SUBMITTED = """
            SELECT i.id,c.connection_id,i.acting_connection_id=c.connection_id AS acting,
                   p.id AS parent,p.repository_id,p.name_with_owner,p.number,v.native_id AS member,v.state,v.is_dismissed AS dismissed,
                   v.submitted_at,v.body,v.commit_id AS sha,v.updated_at AS observed_at,
                   a.server_id,a.native_number,a.type,a.native_number=p.author AS by_author
            FROM (
            """ + GitHubSubjects.SUBJECTS + """
            ) p JOIN item_connection c ON c.workspace_id=p.workspace_id AND c.connection_id=p.connection_id
                 AND c.parent_item_id=p.id
            JOIN item i ON i.workspace_id=c.workspace_id AND i.id=c.item_id
                 AND i.server_id=p.server_id AND i.kind='github.pull_request_review' AND i.removed_at IS NULL
            JOIN github.review v ON v.server_id=i.server_id AND v.pull_request_id=p.row_id
                 AND v.native_id=i.native_number
            JOIN public.provider_user a ON a.id=v.author_id AND a.server_id=v.server_id
            WHERE i.workspace_id=? AND p.kind='github.pull_request'
              AND v.submitted_at IS NOT NULL AND v.state<>'PENDING' AND NOT v.authored_text_erased
              AND NOT public.person_identity_erased(a.server_id,a.provider_user_key,'')
              AND (? OR i.id=ANY(?)) AND (? OR p.repository_id=ANY(?))
            """;

    private static JdbcClient.StatementSpec submitted(JdbcClient.StatementSpec query, ItemAccess<Scope> grant) {
        var scope = grant.parameters();
        return permitted(query.params(scope.workspaceId(), scope.connectionId(), scope.workspaceId()), grant)
                .params(scope.system(), scope.repositories(Feature.FILES));
    }

    private static Submission submission(ResultSet row, int index) throws SQLException {
        return new Submission(
                row.getLong("connection_id"),
                row.getLong("repository_id"),
                row.getString("name_with_owner"),
                row.getInt("number"),
                row.getString("id"),
                row.getString("parent"),
                row.getString("sha"),
                decision(row));
    }

    public Optional<Submission> submission(ItemAccess<Scope> grant, String item) {
        if (!item.matches("[1-9][0-9]{0,18}")) return Optional.empty();
        return submitted(jdbc.sql(SUBMITTED + " AND CAST(i.id AS text)=?"), grant)
                .param(item)
                .query(GitHubSelection::submission)
                .optional();
    }

    public Optional<Submission> submissionAt(ItemAccess<Scope> grant, String repository, int number, String nativeId) {
        return submitted(jdbc.sql(SUBMITTED + """
                AND lower(p.name_with_owner)=lower(?) AND p.number=? AND CAST(v.native_id AS text)=?
                """), grant)
                .params(repository, number, nativeId)
                .query(GitHubSelection::submission)
                .optional();
    }

    private List<Located> findReviews(List<ItemAccess<Scope>> access, Find find) {
        String matching = SUBMITTED + """
                AND strpos(lower(p.name_with_owner || '#' || p.number || ' ' || v.state || ' ' ||
                                 coalesce(v.body,'')),lower(?))>0
                """;
        String copies = String.join(" UNION ALL ", Collections.nCopies(access.size(), matching));
        var query = jdbc.sql("SELECT DISTINCT ON (id) * FROM (" + copies
                + ") permitted ORDER BY id,acting DESC NULLS LAST,connection_id LIMIT ? OFFSET ?");
        for (var grant : access) submitted(query, grant).param(find.filter().strip());
        return query
                .params(find.page().limit() + 1, find.page().offset())
                .query(GitHubSelection::submission)
                .list()
                .stream()
                .map(review -> new Located(review.connection(), review.address(), Optional.empty()))
                .toList();
    }

    record Times(@Nullable Instant createdAt, @Nullable Instant resolvedAt) {}

    public Map<String, Times> times(Work work) {
        var query = ItemKind.GITHUB_PULL_REQUEST.equals(work.kind()) ? jdbc.sql("""
                SELECT 'issue:' || c.native_id AS member,c.created_at,NULL AS resolved_at
                FROM github.comment c
                JOIN active_connection a ON a.server_id=c.server_id AND a.workspace_id=:workspace
                  AND a.connection_id=:connection AND a.kind='GITHUB'
                WHERE c.pull_request_id=:row AND NOT c.authored_text_erased
                UNION ALL
                SELECT 'review:' || c.native_id,c.created_at,t.resolved_at
                FROM github.review_comment c JOIN github.review_thread t ON t.id=c.thread_id
                  AND t.pull_request_id=c.pull_request_id
                JOIN active_connection a ON a.server_id=c.server_id AND a.workspace_id=:workspace
                  AND a.connection_id=:connection AND a.kind='GITHUB'
                WHERE c.pull_request_id=:row AND NOT c.authored_text_erased
                """) : jdbc.sql("""
                SELECT 'issue:' || c.native_id AS member,c.created_at,NULL::timestamptz AS resolved_at
                FROM github.comment c
                JOIN active_connection a ON a.server_id=c.server_id AND a.workspace_id=:workspace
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
