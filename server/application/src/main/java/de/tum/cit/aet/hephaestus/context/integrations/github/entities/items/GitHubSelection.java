package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Find;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Located;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads.ItemAccess;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartList;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.HeadCheckRuns;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.DiscussionEntries;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryKey;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.context.evidence.capture.CapturedReferences;
import de.tum.cit.aet.hephaestus.context.integrations.git.queries.GitChanges;
import de.tum.cit.aet.hephaestus.context.integrations.git.queries.GitMergeHistory;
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
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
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
class GitHubSelection implements AccessRule<GitHubScope> {
    private final RepositoryReadAccess access;
    private final JdbcClient jdbc;
    private final GitMergeHistory history;
    private final PullRequestRepository pulls;

    @Override
    public GitHubScope decide(Reader reader, Request request) {
        boolean system = reader.accountId() == 0;
        if (system && !Set.of("WORK", "SHARED", "REVIEW").contains(request.purpose()))
            throw new SecurityException("No GitHub reader");
        return new GitHubScope(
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
            List<ItemContent.Person> others,
            @Nullable Boolean draft,
            @Nullable String base) {
        /** The item in the version of its fields. The head commit is the version of the item. */
        Address address() {
            return Address.item(kind, id).at(updated);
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

    /**
     * Who did something to the work of row {@code s}, each as role and number. A reviewer submitted a review, and an
     * approver stands by an approval: no later decision of the same person replaced it and nobody dismissed it.
     */
    private static final String PEOPLE = """
            ARRAY(SELECT done.role || ':' || person.native_number
                FROM (
                    SELECT 'merged_by' AS role,merged_by_id AS user_id FROM github.pull_request
                    WHERE id=s.row_id AND merged_at IS NOT NULL
                    UNION SELECT 'closed_by',closed_by_id FROM github.pull_request
                    WHERE id=s.row_id AND state='CLOSED' AND closed_at IS NOT NULL
                    UNION SELECT 'closed_by',closed_by_id FROM github.issue
                    WHERE id=s.row_id AND state='CLOSED' AND closed_at IS NOT NULL
                    UNION SELECT 'assignee',user_id FROM github.pull_request_assignee WHERE pull_request_id=s.row_id
                    UNION SELECT 'assignee',user_id FROM github.issue_assignee WHERE issue_id=s.row_id
                    UNION SELECT 'requested_reviewer',user_id FROM github.requested_reviewer
                    WHERE pull_request_id=s.row_id
                    UNION SELECT 'reviewer',v.author_id FROM github.review v
                    JOIN github.pull_request pull ON pull.id=v.pull_request_id
                    WHERE v.pull_request_id=s.row_id AND v.submitted_at IS NOT NULL AND v.state<>'PENDING'
                      AND NOT v.authored_text_erased AND v.author_id IS DISTINCT FROM pull.author_id
                    UNION SELECT 'approver',decision.author_id FROM (
                        SELECT DISTINCT ON (author_id) author_id,state FROM github.review
                        WHERE pull_request_id=s.row_id AND NOT is_dismissed AND NOT authored_text_erased
                          AND state IN ('APPROVED','CHANGES_REQUESTED')
                        ORDER BY author_id,submitted_at DESC NULLS FIRST,id DESC
                    ) decision WHERE decision.state='APPROVED'
                ) done
                JOIN public.provider_user person ON person.id=done.user_id AND person.server_id=s.server_id
                    AND NOT public.person_identity_erased(person.server_id,person.provider_user_key,'')
                ORDER BY done.role,person.native_number) AS people
            """;

    private static String withPeople(String subjects) {
        return "SELECT s.*," + PEOPLE + " FROM (" + subjects + ") s";
    }

    private JdbcClient.StatementSpec visible(ItemAccess<GitHubScope> grant, boolean files, String filter) {
        return bind(jdbc.sql(withPeople(VISIBLE + filter)), grant, files);
    }

    private static JdbcClient.StatementSpec bind(
            JdbcClient.StatementSpec query, ItemAccess<GitHubScope> grant, boolean files) {
        var scope = grant.parameters();
        return permitted(query.params(scope.workspaceId(), scope.connectionId()), grant)
                .params(
                        scope.system(),
                        scope.repositories(Feature.ISSUES),
                        scope.repositories(files ? Feature.FILES : Feature.CHANGES));
    }

    static JdbcClient.StatementSpec permitted(JdbcClient.StatementSpec query, ItemAccess<GitHubScope> grant) {
        return query.params(
                grant.permitted().isEmpty(),
                new SqlArrayValue(
                        "bigint",
                        grant.permitted().orElse(Set.of()).stream()
                                .map(Long::valueOf)
                                .toArray()));
    }

    // A later read can supply the draft flag, or the people of the work, without changing the provider's timestamp.
    private static String fieldsVersion(ResultSet row) throws SQLException {
        var version =
                new StringBuilder(row.getTimestamp("updated_at").toInstant().toString());
        if (ItemKind.GITHUB_PULL_REQUEST.equals(row.getString("kind")))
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

    private static List<Work> rows(GitHubScope scope, JdbcClient.StatementSpec query) {
        return rows(new Receiver(scope.workspaceId(), scope.connectionId()), query);
    }

    // Only for a verified message on the selected installation. A reader still needs its own grant.
    public Optional<Work> delivered(Receiver receiver, GitHubSubjects.Subject item) {
        var query = jdbc.sql(withPeople(GitHubSubjects.SUBJECTS
                        + " AND i.id=? AND w.node_id=? AND actor.connection_id=c.connection_id"))
                .params(receiver.workspaceId(), receiver.connectionId(), item.itemId(), item.nodeId());
        return rows(receiver, query).stream().findFirst();
    }

    private static List<Work> rows(Receiver receiver, JdbcClient.StatementSpec query) {
        return query.query((row, index) -> {
                    String updated = row.getTimestamp("updated_at").toInstant().toString();
                    var author = person(row, "author");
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
                            fieldsVersion(row),
                            row.getString("title"),
                            Objects.requireNonNullElse(row.getString("body"), ""),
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

    public Optional<Work> one(ItemAccess<GitHubScope> access, String id, boolean files) {
        if (!id.matches("[1-9][0-9]{0,18}")) return Optional.empty();
        return rows(
                        access.parameters(),
                        visible(access, files, " AND CAST(i.id AS text)=?").param(id))
                .stream()
                .findFirst();
    }

    public List<Work> list(ItemAccess<GitHubScope> access, int offset, int limit) {
        return rows(
                access.parameters(),
                visible(access, false, " ORDER BY i.id LIMIT ? OFFSET ?").params(limit, offset));
    }

    /** The item of a repository, with its row and its name. */
    record Root(String id, long repositoryId, String name) {}

    private static final String ROOT = """
            SELECT r.id,r.name_with_owner
            FROM item root JOIN item_connection c ON c.workspace_id=root.workspace_id AND c.item_id=root.id
                AND c.parent_item_id IS NULL
            JOIN active_connection active ON active.workspace_id=c.workspace_id
                AND active.connection_id=c.connection_id AND active.server_id=root.server_id AND active.kind='GITHUB'
            JOIN github.repository r ON r.server_id=root.server_id AND r.native_id=root.native_number
            JOIN github.connected_repository selected ON selected.workspace_id=c.workspace_id
                AND selected.connection_id=c.connection_id AND selected.server_id=r.server_id
                AND selected.native_id=r.native_id AND selected.name_with_owner=r.name_with_owner
            WHERE root.workspace_id=? AND c.connection_id=? AND root.kind='github.repository'
                AND root.removed_at IS NULL
                AND (? OR root.id=ANY(?))
                AND (? OR r.id=ANY(?) OR r.id=ANY(?))
                AND CAST(root.id AS text)=?
            """;

    /** The repository itself, for a reader of its issues or of its pull requests. */
    public Optional<Root> root(ItemAccess<GitHubScope> grant, String id) {
        if (!id.matches("[1-9][0-9]{0,18}")) return Optional.empty();
        return bind(jdbc.sql(ROOT), grant, false)
                .param(id)
                .query((row, index) -> new Root(id, row.getLong(1), row.getString(2)))
                .list()
                .stream()
                .findFirst();
    }

    /** There is no proof of a whole 90-day history. Silence proves neither a sole author nor a lack of issues. */
    public Map<String, String> repositoryFacts(ItemAccess<GitHubScope> grant, long rootItemId, Set<Feature> allowed) {
        boolean issues = allowed.contains(Feature.ISSUES);
        boolean pullsAllowed = allowed.contains(Feature.CHANGES);
        if (!issues && !pullsAllowed) return Map.of();
        var query = jdbc.sql("""
                WITH recent AS (
                """ + VISIBLE + """
                    AND c.parent_item_id=?
                    AND ((? AND i.kind='github.issue') OR (? AND i.kind='github.pull_request'))
                    AND w.created_at BETWEEN CURRENT_TIMESTAMP - INTERVAL '90 days' AND CURRENT_TIMESTAMP
                )
                SELECT bool_or(v.kind='github.issue') AS has_issue,
                       count(DISTINCT link.account_id) >= 2 AS several_authors
                FROM recent v
                LEFT JOIN public.standing_link_view link ON v.kind='github.pull_request' AND v.author_type='USER'
                    AND link.server_id=v.server_id AND link.provider_team_id=''
                    AND link.provider_user_key=v.author_key
                """);
        var fields = bind(query, grant, false)
                .params(rootItemId, issues, pullsAllowed)
                .query((row, index) -> {
                    var recent = new HashMap<String, String>();
                    if (row.getBoolean("has_issue")) recent.put("recentIssue", "true");
                    if (row.getBoolean("several_authors")) recent.put("severalChangeAuthors", "true");
                    return recent;
                })
                .single();
        if (!pullsAllowed || !allowed.contains(Feature.FILES)) return Map.copyOf(fields);
        var merged = jdbc.sql("""
                WITH visible AS (
                """ + VISIBLE + """
                    AND c.parent_item_id=? AND i.kind='github.pull_request'
                    AND w.merged_at IS NOT NULL AND w.base_sha IS NOT NULL AND w.head_sha IS NOT NULL
                )
                SELECT v.repository_id,v.base_sha,v.head_sha,p.merge_commit_sha
                FROM visible v JOIN github.pull_request p ON p.id=v.row_id AND p.server_id=v.server_id
                WHERE p.merge_commit_sha IS NOT NULL
                ORDER BY v.merged_at DESC, v.id DESC
                """);
        var counts = bind(merged, grant, true).param(rootItemId).query(row -> {
            return history.counts(() -> row.next()
                    ? new GitMergeHistory.Merge(
                            new RepositoryKey(grant.parameters().workspaceId(), row.getLong("repository_id")),
                            row.getString("base_sha"),
                            row.getString("head_sha"),
                            row.getString("merge_commit_sha"),
                            null)
                    : null);
        });
        fields.putAll(counts);
        return Map.copyOf(fields);
    }

    public long count(ItemAccess<GitHubScope> access) {
        return bind(jdbc.sql("SELECT count(*) FROM (" + VISIBLE + ") permitted"), access, false)
                .query(Long.class)
                .single();
    }

    public List<Located> find(List<ItemAccess<GitHubScope>> access, Find find) {
        if (access.isEmpty()) return List.of();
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

    public Optional<PartList> checks(Work work) {
        var receiver = work.receiver();
        return pulls.findForChecks(
                        receiver.workspaceId(),
                        receiver.connectionId(),
                        Long.parseLong(work.id()),
                        work.row(),
                        work.version())
                .map(pull -> checks(
                                pull,
                                pulls.findHeadCheckRuns(receiver.workspaceId(), Objects.requireNonNull(pull.getId()))
                                        .orElse(null))
                        .digested(Address.item(work.kind(), work.id())));
    }

    private static void put(Map<String, String> fields, String name, @Nullable Object value) {
        if (value != null) fields.put(name, value.toString());
    }

    /**
     * Each check run and status of the head commit as one job. The merge decision and the state of all jobs together
     * are fields of the answer for the type: they need the access that the jobs need.
     */
    static PartList checks(PullRequest pull, @Nullable HeadCheckRuns stored) {
        String head = Objects.requireNonNull(pull.getHeadRefOid());
        var runs = stored != null && head.equals(stored.sha()) ? stored : null;
        var together = new HashMap<String, String>();
        put(together, "commit", head);
        put(together, "mergeStateStatus", pull.getMergeStateStatus());
        if (head.equals(pull.getHeadCheckSha())) {
            put(together, "state", pull.getHeadCheckState());
            put(together, "observedAt", pull.getHeadCheckObservedAt());
        }
        if (runs == null) return new PartList(List.of(), Optional.of(Gap.INCOMPLETE)).with(together);
        put(together, "runsObservedAt", runs.observedAt());
        put(together, "limitation", runs.limitation());
        var jobs = new ArrayList<ItemContent.Part>();
        var seen = new HashSet<String>();
        var keys = new HashMap<String, Integer>();
        boolean incomplete = !runs.complete();
        for (var run : runs.runs()) {
            var occurrence = run.occurrence();
            if (occurrence == null || occurrence.nodeId().isBlank() || !seen.add(occurrence.nodeId())) {
                incomplete = true;
                continue;
            }
            // A rerun is the same job, so the key names who made the job and what it is called. GitHub states no
            // order for two jobs with the same two names, so a rerun can exchange the numbers of such jobs.
            var name = Objects.requireNonNullElse(
                            run.group(), occurrence.kind().name().toLowerCase(Locale.ROOT)) + "/" + run.name();
            int number = keys.merge(name, 1, Integer::sum);
            var fields = new HashMap<String, String>();
            put(fields, "commit", head);
            put(fields, "kind", occurrence.kind());
            put(fields, "name", run.name());
            put(fields, "appId", occurrence.appId());
            put(fields, "app", run.group());
            put(fields, "status", occurrence.status());
            put(fields, "conclusion", occurrence.conclusion());
            put(fields, "startedAt", run.startedAt());
            put(fields, "finishedAt", run.finishedAt());
            put(fields, "url", run.url());
            jobs.add(new ItemContent.Part(
                            PartType.CI_JOB,
                            number == 1 ? name : name + " #" + number,
                            head,
                            ItemContent.Format.TEXT,
                            run.name() + ": " + run.state())
                    .fields(fields));
        }
        return new PartList(jobs, incomplete ? Optional.of(Gap.INCOMPLETE) : Optional.empty()).with(together);
    }

    /**
     * The submitted reviews of a pull request. GitHub keeps a submitted review, so the list is complete when
     * Hephaestus has read all reviews once and shows each of them.
     */
    public PartList reviews(Work work) {
        var receiver = work.receiver();
        // Count before the list is read: a review that arrives between the two reads only adds to the list.
        var submitted = jdbc.sql("""
                SELECT (SELECT count(*) FROM github.review v
                        WHERE v.pull_request_id=p.id AND v.server_id=p.server_id
                          AND v.submitted_at IS NOT NULL AND v.state<>'PENDING')
                FROM github.pull_request p
                JOIN active_connection active ON active.server_id=p.server_id AND active.kind='GITHUB'
                WHERE active.workspace_id=? AND active.connection_id=? AND p.id=? AND p.head_sha=?
                  AND p.reviews_read_whole_at IS NOT NULL
                """)
                .params(receiver.workspaceId(), receiver.connectionId(), work.row(), work.version())
                .query(Long.class)
                .optional();
        var reviews = jdbc.sql("""
                 SELECT p.number, v.native_id AS part_key, v.state, v.is_dismissed AS dismissed, v.submitted_at,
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
                .params(receiver.workspaceId(), receiver.connectionId(), work.row(), work.version())
                .query((row, index) -> {
                    if (index < 500)
                        CapturedReferences.include(DiscussionEntries.Kind.REVIEW_DECISION, row.getLong("part_key"));
                    return decision(row);
                })
                .list();
        var listed = reviews.stream().limit(500).toList();
        var item = Address.item(work.kind(), work.id());
        if (submitted.isEmpty())
            return PartList.lacking(listed, "reviews from before Hephaestus read this pull request whole")
                    .digested(item);
        if (reviews.size() > 500)
            return PartList.lacking(listed, "reviews after the first 500").digested(item);
        if (submitted.get() > listed.size())
            return PartList.lacking(listed, "reviews whose writer is erased or not known")
                    .digested(item);
        return new PartList(listed, Optional.empty()).digested(item);
    }

    /** One submitted review: its words, and its decision as fields. */
    private static ItemContent.Part decision(ResultSet row) throws SQLException {
        var fields = new HashMap<String, String>();
        var author = new PersonIdentity(row.getLong("server_id"), row.getString("native_number"), null);
        put(fields, "pullRequest", row.getInt("number"));
        put(fields, "state", row.getString("state"));
        put(fields, "byAuthor", row.getObject("by_author", Boolean.class));
        if (row.getString("type") != null) put(fields, "bot", "BOT".equals(row.getString("type")));
        put(fields, "dismissed", row.getBoolean("dismissed"));
        var submitted = instant(row, "submitted_at");
        put(fields, "observedAt", instant(row, "observed_at"));
        put(fields, "commit", row.getString("sha"));
        var key = row.getString("part_key");
        var part = new ItemContent.Part(
                        PartType.REVIEW,
                        key,
                        key,
                        ItemContent.Format.TEXT,
                        Objects.requireNonNullElse(row.getString("body"), ""))
                .fields(fields);
        return part.by(author, null, submitted);
    }

    record Times(@Nullable Instant createdAt, @Nullable Instant resolvedAt) {}

    public Map<String, Times> times(Work work) {
        var query = ItemKind.GITHUB_PULL_REQUEST.equals(work.kind()) ? jdbc.sql("""
                SELECT 'issue:' || c.native_id AS part_key,c.created_at,NULL AS resolved_at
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
                SELECT 'issue:' || c.native_id AS part_key,c.created_at,NULL::timestamptz AS resolved_at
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
                        row.getString("part_key"), new Times(instant(row, "created_at"), instant(row, "resolved_at"))))
                .list()
                .stream()
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }
}
