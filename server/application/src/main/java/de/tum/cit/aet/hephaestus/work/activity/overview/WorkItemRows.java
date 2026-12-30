package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.TimeIdCursor;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkItemRowDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkItemRowDTO.PersonRefDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkItemRowDTO.WorkLabelDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkItemRowDTO.WorkPersonDTO;
import de.tum.cit.aet.hephaestus.work.people.PersonKeys;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemQueryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemReferences;
import de.tum.cit.aet.hephaestus.work.scm.workspace.place.ScmPlaces;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.PlaceReader.Person;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Source;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.hibernate.Session;
import org.hibernate.query.NativeQuery;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The stored pull requests, merge requests and issues that one reader may open in the tool. Every read builds its
 * statement in {@link Statement}, so the rows of a list and the number of a count come from one text. Which
 * repositories the reader may read is part of that text: no row is removed after the query.
 */
// One snapshot: the repositories that the reader may read, the rows and their number come from the same commit.
@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class WorkItemRows {
    static final int GROUPS = 500;
    private static final Pattern MEMBER = Pattern.compile("member[.]([1-9][0-9]{0,17})");
    private static final Pattern ACCOUNT = Pattern.compile("(?:github|gitlab)[.]account[.]([1-9][0-9]{0,17})");
    private static final String PULL = "'" + ScmItemEvents.PULL_REQUEST.value() + "'";
    private static final String ISSUE = "'" + ScmItemEvents.ISSUE.value() + "'";
    private static final String PLACE = "(lower(provider.type)||'.repository.'||r.id)";
    private static final String LAST = "coalesce(w.updated_at,w.created_at)";
    private static final String OPEN = "w.state='OPEN' AND NOT coalesce(w.is_draft,false)";
    private static final String MERGED = "(w.state='MERGED' OR coalesce(w.is_merged,false))";
    private static final String SUBMITTED = "('APPROVED','CHANGES_REQUESTED','COMMENTED')";
    // GitHub removes a request when the reviewer answers. GitLab keeps the reviewer with a state.
    private static final String ASKED = "(q.review_state IS NULL OR q.review_state IN ('UNREVIEWED','REVIEW_STARTED'))";
    /** What the reader may read of each repository, one row for each kind; {@code files} is 1 if its files too. */
    private static final String READABLE = readable("readable");
    // The checks belong to the code: a reader without the files does not learn their result. A result of an earlier
    // commit says nothing about this one. Only a failure is read here: while a run waits for an approval, a stored
    // failure still holds, and no list calls the checks passed (HeadCheckRuns.effectiveState).
    private static final String CHECKS =
            "(CASE WHEN readable.files=1 AND w.head_check_sha=w.head_ref_oid THEN w.head_check_state END)";
    /** The one thing that an open pull or merge request waits for: the first that holds. */
    private static final String LANE = "(CASE WHEN coalesce(w.is_draft,false) THEN 'draft'"
            + " WHEN w.review_decision='CHANGES_REQUESTED' THEN 'changes' WHEN " + CHECKS + "='FAILURE' THEN 'failed'"
            + " WHEN EXISTS (SELECT 1 FROM pull_request_requested_reviewers q WHERE q.pull_request_id=w.id AND "
            + ASKED + ") OR EXISTS (SELECT 1 FROM pull_request_requested_team t WHERE t.pull_request_id=w.id)"
            + " THEN 'review' WHEN w.review_decision='APPROVED' THEN 'merge' ELSE 'open' END)";
    /** Every item has exactly one. An open issue waits for nothing that is stored, so it is only open. */
    private static final String STATUS = "(CASE WHEN " + MERGED + " THEN 'merged' WHEN w.state<>'OPEN' THEN 'closed'"
            + " WHEN w.issue_type='ISSUE' THEN 'open' ELSE " + LANE + " END)";
    /** While work waits for a review, its reviewers are the people who are still asked, and not who reviewed before. */
    private static final String ANSWERED = STATUS + "<>'review'";

    private static final String TYPE = "(provider.type||':'||i.kind)";
    static final int LATEST = 3;
    /** The first code review by a person other than the author. An automated account is no person. */
    private static final String FIRST_REVIEW = "(SELECT min(v.submitted_at) FROM pull_request_review v"
            + " JOIN \"user\" a ON a.id=v.author_id WHERE v.pull_request_id=w.id AND v.provider_id=w.provider_id"
            + " AND v.author_id<>w.author_id AND v.state IN " + SUBMITTED + " AND a.type='USER'"
            + " AND NOT EXISTS (SELECT 1 FROM activity_automation machine"
            + " WHERE machine.workspace_id=i.workspace_id AND machine.user_id=a.id))";

    private static final String JOINS = "FROM item i"
            + " JOIN item root ON root.workspace_id=i.workspace_id AND root.id=i.parent_id AND root.kind='"
            + ScmItemEvents.REPOSITORY.value() + "' AND root.parent_id IS NULL AND root.removed_at IS NULL"
            + " AND root.connection_id=i.connection_id AND root.source_tool=i.source_tool"
            + " JOIN repository r ON r.id=root.source_id"
            + " JOIN identity_provider_view provider ON provider.id=r.provider_id AND provider.type=i.source_tool"
            + " JOIN issue w ON w.id=i.source_id AND w.provider_id=r.provider_id AND w.repository_id=r.id"
            + " JOIN " + READABLE + " ON readable.connection_id=i.connection_id AND readable.repository_id=r.id"
            + " AND readable.kind=i.kind";
    /** What the reference of an item asks too, so that every counted item can be shown. */
    private static final String CONDITIONS = " WHERE i.workspace_id=:workspaceId AND i.removed_at IS NULL"
            + " AND w.deleted_at IS NULL AND w.number>0 AND w.created_at IS NOT NULL"
            + " AND NOT w.hidden_as_confidential AND NOT w.authored_text_erased"
            + " AND ((i.kind=" + ISSUE + " AND w.issue_type='ISSUE') OR (i.kind=" + PULL
            + " AND w.issue_type='PULL_REQUEST'))"
            + " AND EXISTS (SELECT 1 FROM " + ScmItemQueryRepository.ACTIVE_MONITORS
            + " monitor WHERE monitor.workspace_id=i.workspace_id AND monitor.connection_id=i.connection_id"
            + " AND monitor.provider_id=r.provider_id AND monitor.native_id=r.native_id"
            + " AND monitor.name_with_owner=r.name_with_owner)";
    /**
     * Two connections can import the same work, each with its own item. The reader sees it once, through the first item
     * that they may open: its connection alone says what they may read of it. This holds before any filter.
     */
    private static final String ONCE = " AND NOT EXISTS (SELECT 1 FROM item twin"
            + " JOIN item twin_root ON twin_root.workspace_id=twin.workspace_id AND twin_root.id=twin.parent_id"
            + " AND twin_root.kind='" + ScmItemEvents.REPOSITORY.value() + "' AND twin_root.source_id=r.id"
            + " AND twin_root.parent_id IS NULL AND twin_root.removed_at IS NULL"
            + " AND twin_root.connection_id=twin.connection_id AND twin_root.source_tool=twin.source_tool"
            + " JOIN " + readable("open") + " ON open.connection_id=twin.connection_id AND open.repository_id=r.id"
            + " AND open.kind=twin.kind"
            + " WHERE twin.workspace_id=i.workspace_id AND twin.source_tool=i.source_tool AND twin.kind=i.kind"
            + " AND twin.source_id=i.source_id AND twin.id<i.id AND twin.removed_at IS NULL"
            + " AND EXISTS (SELECT 1 FROM " + ScmItemQueryRepository.ACTIVE_MONITORS
            + " monitor WHERE monitor.workspace_id=twin.workspace_id AND monitor.connection_id=twin.connection_id"
            + " AND monitor.provider_id=r.provider_id AND monitor.native_id=r.native_id"
            + " AND monitor.name_with_owner=r.name_with_owner))";

    private static String readable(String name) {
        return "unnest(CAST(:connections AS bigint[]),CAST(:repositories AS bigint[]),CAST(:kinds AS text[]),"
                + "CAST(:files AS bigint[])) AS " + name + "(connection_id,repository_id,kind,files)";
    }

    private static final Map<Feature, String> KINDS =
            Map.of(Feature.ISSUES, ScmItemEvents.ISSUE.value(), Feature.CHANGES, ScmItemEvents.PULL_REQUEST.value());
    private static final Map<String, String> GROUP = Map.of("type", TYPE, "status", STATUS, "place", PLACE);

    private final RepositoryReadAccess access;
    private final ScmItemReferences references;
    private final ScmPlaces accounts;
    private final PersonKeys keys;
    private final WorkTypes types;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    /**
     * A question with its keys resolved for one reader.
     *
     * @param types the asked types as {@link WorkTypes.Type#code()}; null if no type was asked
     * @param places the keys of the asked places and the places inside them; null if no place was asked
     * @param persons the keys of the asked people; null if no person was asked
     * @param users the stored accounts behind {@code persons}, resolved with the rows; null before that
     * @param from the start of the period, included; null if the question has no period
     * @param to the end of the period, excluded
     * @param personal whether the answer is about people, by a filter or by its groups
     * @param changes whether the answer holds only pull and merge requests
     */
    record Filter(
            WorkItemQuery query,
            @Nullable Set<String> types,
            @Nullable Set<String> places,
            @Nullable Set<String> persons,
            @Nullable Set<Long> users,
            @Nullable Instant from,
            @Nullable Instant to,
            boolean personal,
            boolean changes) {
        private static final Filter ALL =
                new Filter(new WorkItemQuery(new TreeMap<>()), null, null, null, null, null, null, false, false);

        Filter with(WorkItemQuery other) {
            return new Filter(other, types, places, persons, users, from, to, personal, changes);
        }

        Filter with(Set<Long> resolved) {
            return new Filter(query, types, places, persons, resolved, from, to, personal, changes);
        }
    }

    /**
     * What one reader may open, read once for all questions of one answer. It holds only in the transaction that read
     * it: later the reader may have lost access.
     */
    record Admitted(long workspaceId, long accountId, Map<Source, Set<Feature>> grants) {}

    record Listed(List<WorkItemRowDTO> content, @Nullable TimeIdCursor next) {}

    /**
     * @param before the same group in the period before; null if it was not counted
     * @param oldest the earliest opening in the group
     * @param latest the items with the latest recorded changes in the group, latest first
     */
    record Group(
            Map<String, String> by,
            int count,
            @Nullable Integer before,
            @Nullable Instant oldest,
            List<Latest> latest,
            boolean automated) {}

    record Latest(long itemId, Instant at) {}

    record Stored(long connectionId, long workId) {}

    record Located(ItemRef ref, ProviderReference.Origin origin, String place) {}

    /** @param total null if the reader may read no repository with the asked kind of work: that is not zero */
    record Counted(@Nullable Integer total, @Nullable Integer before, List<Group> groups, boolean more) {}

    record Measured(
            Map<String, String> by,
            int count,
            @Nullable Long lower,
            @Nullable Long median,
            @Nullable Long upper) {}

    private static final String ROW =
            "SELECT i.id,i.kind,i.source_id,i.parent_id,i.connection_id,i.source_tool," + PLACE
                    + "," + STATUS + """
            ,w.issue_type='PULL_REQUEST',w.comments_count,
            CASE WHEN readable.files=1 THEN w.head_ref_name END,CASE WHEN readable.files=1 THEN w.base_ref_name END,
            w.created_at,w.closed_at,w.merged_at,""" + LAST + """
            ,w.author_id,
            (SELECT ms.title FROM milestone ms WHERE ms.id=w.milestone_id AND ms.provider_id=w.provider_id
                AND NOT ms.authored_text_erased)\s""";

    @Transactional(propagation = Propagation.MANDATORY)
    Admitted admit(long workspaceId, long accountId) {
        return new Admitted(workspaceId, accountId, access.features(workspaceId, accountId));
    }

    /** The rows of these items that the reader may open, by item. */
    Map<Long, WorkItemRowDTO> rows(long workspaceId, long accountId, Collection<Long> itemIds) {
        if (itemIds.isEmpty()) return Map.of();
        var reader = admit(workspaceId, accountId);
        var statement = new Statement(reader, Filter.ALL);
        statement.numbers.put("items", itemIds.toArray(Long[]::new));
        var found = statement
                .query(session(), ROW + statement.text("") + " AND i.id=ANY(CAST(:items AS bigint[]))")
                .getResultList();
        return items(reader, found).stream()
                .collect(Collectors.toMap(row -> Long.valueOf(row.id()), Function.identity()));
    }

    /**
     * Where stored work is, for the work that the list would show this reader. An event belongs to the connection that
     * recorded it, and it is there only if that connection gives the reader the work. The item is the one of the list.
     */
    Map<Stored, Located> located(long workspaceId, long accountId, Collection<Long> workIds) {
        var reader = admit(workspaceId, accountId);
        var statement = new Statement(reader, Filter.ALL, false);
        statement.numbers.put("works", workIds.toArray(Long[]::new));
        var admitted = new ArrayList<Stored>();
        var first = new HashMap<Long, Located>();
        for (var row : statement
                .query(
                        session(),
                        "SELECT i.id,i.kind,i.source_id,i.parent_id,i.connection_id,i.source_tool," + PLACE
                                + ",provider.server_url " + statement.text("")
                                + " AND w.id=ANY(CAST(:works AS bigint[])) ORDER BY i.id")
                .getResultList()) {
            var ref = ref(workspaceId, row);
            admitted.add(new Stored(number(row[4]), number(row[2])));
            first.putIfAbsent(
                    number(row[2]),
                    new Located(
                            ref,
                            ProviderReference.Origin.connection(
                                    number(row[4]), IntegrationKind.fromName((String) row[5]), (String) row[7]),
                            (String) row[6]));
        }
        var result = new HashMap<Stored, Located>();
        for (var stored : admitted) result.put(stored, Objects.requireNonNull(first.get(stored.workId())));
        return result;
    }

    private static ItemRef ref(long workspaceId, Object[] row) {
        return new ItemRef(
                workspaceId,
                number(row[0]),
                new ItemKind((String) row[1]),
                number(row[2]),
                number(row[3]),
                null,
                number(row[4]),
                (String) row[5]);
    }

    /** @param oldestFirst by opening, oldest first; otherwise by the latest recorded change, newest first */
    Listed page(
            long workspaceId,
            long accountId,
            Filter filter,
            boolean oldestFirst,
            @Nullable TimeIdCursor after,
            int size) {
        return page(admit(workspaceId, accountId), filter, oldestFirst, after, size);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    Listed page(Admitted reader, Filter filter, boolean oldestFirst, @Nullable TimeIdCursor after, int size) {
        var statement = new Statement(reader, resolved(reader, filter));
        var sql = new StringBuilder(ROW).append(statement.text(""));
        if (after != null) {
            sql.append(
                    oldestFirst
                            ? " AND (w.created_at,i.id)>(:afterAt,:afterId)"
                            : " AND (" + LAST + ",i.id)<(:afterAt,:afterId)");
            statement.values.put("afterAt", after.at());
            statement.values.put("afterId", after.id());
        }
        sql.append(oldestFirst ? " ORDER BY w.created_at,i.id" : " ORDER BY " + LAST + " DESC,i.id DESC")
                .append(" LIMIT :limit");
        statement.values.put("limit", size + 1);
        var rows = statement.query(session(), sql.toString()).getResultList();
        boolean more = rows.size() > size;
        if (more) rows = rows.subList(0, size);
        var content = items(reader, rows);
        TimeIdCursor next = null;
        if (more) {
            var last = rows.getLast();
            next = new TimeIdCursor(Objects.requireNonNull(instant(last[oldestFirst ? 12 : 15])), number(last[0]));
        }
        return new Listed(content, next);
    }

    /**
     * @param previous the same question for the period before; null if the question has no such period
     * @param by keys of {@link #GROUP}, {@code day}, {@code stage} or {@code person}; the service checked them
     */
    Counted counts(long workspaceId, long accountId, Filter filter, @Nullable Filter previous, List<String> by) {
        return counts(admit(workspaceId, accountId), filter, previous, by);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    Counted counts(Admitted reader, Filter asked, @Nullable Filter before, List<String> by) {
        var filter = resolved(reader, asked);
        // Both periods ask for the same people.
        var previous = before == null || filter.users() == null ? before : before.with(filter.users());
        var statement = new Statement(reader, filter);
        if (!statement.offered(session())) return new Counted(null, null, List.of(), false);
        int total = statement.count(session());
        Integer earlierTotal = previous == null ? null : new Statement(reader, previous).count(session());
        if (by.isEmpty()) return new Counted(total, earlierTotal, List.of(), false);
        if (by.contains("stage")) {
            var groups = new ArrayList<Group>();
            for (var stage : List.of("opened", "review", "merged")) {
                var staged = new Statement(reader, filter.with(filter.query().with("stage", stage)));
                var row = staged.span(session());
                Integer earlier = previous == null
                        ? null
                        : new Statement(reader, previous.with(previous.query().with("stage", stage))).count(session());
                groups.add(new Group(
                        Map.of("stage", stage),
                        number(row[0]).intValue(),
                        earlier,
                        instant(row[1]),
                        staged.latest(session()),
                        false));
            }
            return new Counted(total, earlierTotal, groups, false);
        }
        String role = Objects.requireNonNullElse(filter.query().get("role"), "author");
        var expressions = new ArrayList<String>();
        var join = "";
        for (var key : by) {
            String expression = switch (key) {
                case "day" -> "to_char(" + statement.moment() + " AT TIME ZONE 'UTC','YYYY-MM-DD')";
                // A week begins on Monday.
                case "week" -> "to_char(date_trunc('week'," + statement.moment() + " AT TIME ZONE 'UTC'),'YYYY-MM-DD')";
                case "person" -> "CAST(acting.user_id AS text)";
                default -> Objects.requireNonNull(GROUP.get(key));
            };
            expressions.add(expression);
            if (key.equals("person")) join = acting(role, filter.from() != null);
        }
        var sql = "SELECT " + String.join(",", expressions) + ",count(*),min(w.created_at) " + statement.text(join)
                + " GROUP BY "
                + String.join(
                        ",",
                        IntStream.rangeClosed(1, by.size())
                                .mapToObj(Integer::toString)
                                .toList())
                + " ORDER BY "
                // People are never in the order of a number (ADR 0202 rule 3).
                + (by.contains("person")
                        ? "CAST(acting.user_id AS text)=ANY(CAST(:self AS text[])) DESC,max(" + LAST + ")"
                        : "count(*)")
                + " DESC,1 LIMIT "
                + (GROUPS + 1);
        var latest = latest(statement, expressions, join);
        if (by.contains("person"))
            statement.words.put(
                    "self",
                    accounts.linked(reader.workspaceId(), Set.of(reader.accountId())).stream()
                            .map(String::valueOf)
                            .toArray(String[]::new));
        var rows = statement.query(session(), sql).getResultList();
        boolean more = rows.size() > GROUPS;
        if (more) rows = rows.subList(0, GROUPS);
        int person = by.indexOf("person");
        Map<Long, String> personKeys = Map.of();
        Map<Long, Person> accounts = Map.of();
        if (person >= 0) {
            var users = new HashSet<Long>();
            for (var row : rows) if (row[person] != null) users.add(Long.valueOf((String) row[person]));
            accounts = people(reader, users);
            personKeys = keysOf(reader.workspaceId(), accounts);
        }
        // Two accounts of one member make one group.
        var groups = new LinkedHashMap<Map<String, String>, Group>();
        for (var row : rows) {
            var value = new TreeMap<String, String>();
            boolean named = true;
            boolean automated = false;
            for (int index = 0; index < by.size(); index++) {
                String cell = (String) row[index];
                if (index == person) {
                    var account = cell == null ? null : accounts.get(Long.valueOf(cell));
                    automated = account != null && account.automated();
                    cell = cell == null ? null : personKeys.get(Long.valueOf(cell));
                    named = cell != null;
                }
                if (cell != null) value.put(by.get(index), cell);
            }
            // A person that no read may name is in no group.
            if (!named) continue;
            var group = new Group(
                    value,
                    number(row[by.size()]).intValue(),
                    null,
                    // How long work waits for one person is no number to show (ADR 0202 rule 3).
                    person >= 0 ? null : instant(row[by.size() + 1]),
                    latest.getOrDefault(Arrays.asList(Arrays.copyOf(row, by.size())), List.of()),
                    automated);
            groups.merge(value, group, WorkItemRows::sum);
        }
        var ordered = new ArrayList<>(groups.values());
        if (person >= 0) ordered.sort(readerFirst(reader.accountId()));
        return new Counted(total, earlierTotal, List.copyOf(ordered), more);
    }

    /** The latest items of each group, by the values of its keys. */
    private Map<List<Object>, List<Latest>> latest(Statement statement, List<String> expressions, String join) {
        var keys = new StringBuilder();
        for (int index = 0; index < expressions.size(); index++)
            keys.append(expressions.get(index)).append(" AS key").append(index).append(',');
        var sql = "SELECT * FROM (SELECT " + keys + "i.id AS item," + LAST + " AS at,row_number() OVER (PARTITION BY "
                + String.join(",", expressions) + " ORDER BY " + LAST + " DESC,i.id DESC) AS position "
                + statement.text(join) + ") ranked WHERE position<=" + LATEST + " ORDER BY position";
        var result = new HashMap<List<Object>, List<Latest>>();
        int size = expressions.size();
        for (var row : statement.query(session(), sql).getResultList())
            result.computeIfAbsent(Arrays.asList(Arrays.copyOf(row, size)), ignored -> new ArrayList<>())
                    .add(new Latest(number(row[size]), Objects.requireNonNull(instant(row[size + 1]))));
        return result;
    }

    /** @param by keys of {@link #GROUP}; the question holds the measure */
    List<Measured> durations(long workspaceId, long accountId, Filter filter, List<String> by) {
        var reader = admit(workspaceId, accountId);
        var statement = new Statement(reader, filter);
        if (!statement.offered(session())) return List.of();
        String end = "merge".equals(filter.query().get("measure")) ? "w.merged_at" : FIRST_REVIEW;
        String seconds = "greatest(0,extract(epoch FROM (" + end + ")-w.created_at))";
        var select = new StringBuilder("SELECT ");
        for (var key : by) select.append(Objects.requireNonNull(GROUP.get(key))).append(",");
        select.append("count(*)");
        for (var part : List.of("0.25", "0.5", "0.75"))
            select.append(",percentile_cont(")
                    .append(part)
                    .append(") WITHIN GROUP (ORDER BY ")
                    .append(seconds)
                    .append(")");
        var sql = new StringBuilder(select).append(" ").append(statement.text(""));
        if (!by.isEmpty())
            sql.append(" GROUP BY ")
                    .append(String.join(
                            ",",
                            IntStream.rangeClosed(1, by.size())
                                    .mapToObj(Integer::toString)
                                    .toList()))
                    .append(" ORDER BY ")
                    .append(by.size() + 1)
                    .append(" DESC,1 LIMIT ")
                    .append(GROUPS);
        var result = new ArrayList<Measured>();
        for (var row : statement.query(session(), sql.toString()).getResultList()) {
            var value = new TreeMap<String, String>();
            for (int index = 0; index < by.size(); index++) value.put(by.get(index), (String) row[index]);
            int n = by.size();
            result.add(new Measured(
                    value, number(row[n]).intValue(), rounded(row[n + 1]), rounded(row[n + 2]), rounded(row[n + 3])));
        }
        return result;
    }

    /** Whether the reader may read a repository that can hold work of this type. */
    boolean offered(long workspaceId, long accountId, String type) {
        var all = Filter.ALL;
        return new Statement(
                        admit(workspaceId, accountId),
                        new Filter(all.query(), Set.of(type), null, null, null, null, null, false, false))
                .offered(session());
    }

    private static String acting(String role, boolean period) {
        return switch (role) {
            case "assignee" -> " JOIN issue_assignee acting ON acting.issue_id=w.id";
            case "reviewed" ->
                " JOIN LATERAL (SELECT DISTINCT v.author_id AS user_id FROM pull_request_review v"
                        + " WHERE v.pull_request_id=w.id AND v.provider_id=w.provider_id AND v.state IN " + SUBMITTED
                        + " AND v.author_id IS NOT NULL"
                        + (period ? " AND v.submitted_at>=:from AND v.submitted_at<:to" : "")
                        + ") acting ON true";
            case "reviewer" ->
                " JOIN LATERAL (SELECT q.user_id FROM pull_request_requested_reviewers q"
                        + " WHERE q.pull_request_id=w.id AND (" + ASKED + " OR " + ANSWERED + ")"
                        + " UNION SELECT v.author_id FROM pull_request_review v"
                        + " WHERE v.pull_request_id=w.id AND v.provider_id=w.provider_id AND v.state IN " + SUBMITTED
                        + " AND v.author_id IS NOT NULL AND " + ANSWERED + ") acting ON true";
            default -> " JOIN LATERAL (SELECT w.author_id AS user_id WHERE w.author_id IS NOT NULL) acting ON true";
        };
    }

    /** The reader, then everybody by their latest work. The number of a person never decides their place. */
    private static Comparator<Group> readerFirst(long accountId) {
        String self = PersonKeys.ofMember(accountId);
        return Comparator.comparing((Group group) -> !self.equals(group.by().get("person")))
                .thenComparing(group -> group.latest().getFirst().at(), Comparator.reverseOrder())
                .thenComparing(group -> Objects.requireNonNull(group.by().get("person")))
                .thenComparing(group -> group.by().toString());
    }

    private static Group sum(Group left, Group right) {
        return new Group(
                left.by(),
                left.count() + right.count(),
                null,
                earlier(left.oldest(), right.oldest()),
                Stream.concat(left.latest().stream(), right.latest().stream())
                        .distinct()
                        .sorted(NEWEST)
                        .limit(LATEST)
                        .toList(),
                left.automated() && right.automated());
    }

    static final Comparator<Latest> NEWEST =
            Comparator.comparing(Latest::at).thenComparingLong(Latest::itemId).reversed();

    private static @Nullable Instant earlier(@Nullable Instant left, @Nullable Instant right) {
        return left == null ? right : right == null || left.isBefore(right) ? left : right;
    }

    private List<WorkItemRowDTO> items(Admitted reader, List<Object[]> rows) {
        if (rows.isEmpty()) return List.of();
        long workspaceId = reader.workspaceId();
        var refs = new ArrayList<ItemRef>();
        var ids = new ArrayList<Long>();
        var connections = new HashMap<Long, Long>();
        var users = new HashMap<Long, Set<Long>>();
        for (var row : rows) {
            ids.add(number(row[0]));
            refs.add(ref(workspaceId, row));
            connections.put(number(row[0]), number(row[4]));
            var named = users.computeIfAbsent(number(row[4]), ignored -> new HashSet<>());
            if (row[16] != null) named.add(number(row[16]));
        }
        var items = ids.toArray(Long[]::new);
        var labels = new HashMap<Long, List<WorkLabelDTO>>();
        for (var row : session()
                .createNativeQuery("""
                    SELECT i.id,l.name,l.color FROM item i JOIN issue w ON w.id=i.source_id
                    JOIN issue_label il ON il.issue_id=w.id JOIN label l ON l.id=il.label_id AND l.provider_id=w.provider_id
                    WHERE i.workspace_id=:workspaceId AND i.id=ANY(CAST(:items AS bigint[])) ORDER BY l.name,l.id
                    """, Object[].class)
                .setParameter("workspaceId", workspaceId)
                .setParameter("items", items, Long[].class)
                .getResultList())
            labels.computeIfAbsent(number(row[0]), ignored -> new ArrayList<>())
                    .add(new WorkLabelDTO((String) row[1], (String) row[2]));
        // ADR 0202 rule 3: how long a review is asked for is told to the person who is asked, and to nobody about them.
        record Standing(long user, String role, @Nullable Instant asked) {}
        var standing = new HashMap<Long, List<Standing>>();
        for (var row : session()
                .createNativeQuery("""
                    SELECT i.id,x.role,x.user_id,x.asked FROM item i JOIN issue w ON w.id=i.source_id
                    JOIN LATERAL (
                        SELECT 'assignee' AS role,a.user_id,CAST(NULL AS timestamptz) AS asked FROM issue_assignee a WHERE a.issue_id=w.id
                        UNION ALL SELECT 'reviewer',q.user_id,CASE WHEN\s""" + ASKED + " THEN q.requested_at END " + """
                        FROM pull_request_requested_reviewers q
                        WHERE q.pull_request_id=w.id) x ON true
                    WHERE i.workspace_id=:workspaceId AND i.id=ANY(CAST(:items AS bigint[])) ORDER BY x.role,x.user_id
                    """, Object[].class)
                .setParameter("workspaceId", workspaceId)
                .setParameter("items", items, Long[].class)
                .getResultList()) {
            standing.computeIfAbsent(number(row[0]), ignored -> new ArrayList<>())
                    .add(new Standing(number(row[2]), (String) row[1], instant(row[3])));
            Objects.requireNonNull(users.get(Objects.requireNonNull(connections.get(number(row[0])))))
                    .add(number(row[2]));
        }
        var peopleByConnection = accounts.accounts(workspaceId, users);
        var personKeys = keysOf(workspaceId, anyConnection(peopleByConnection));
        var previews = references.preview(workspaceId, reader.accountId(), refs);
        var result = new ArrayList<WorkItemRowDTO>();
        for (var row : rows) {
            long id = number(row[0]);
            var preview = previews.get(id);
            // The statement asks what the reference asks, so this holds unless a row changed its shape between them.
            if (preview == null || !(preview.reference() instanceof ProviderReference.Visible reference))
                throw new IllegalStateException("A listed work item has no reference");
            var people = peopleByConnection.getOrDefault(number(row[4]), Map.of());
            var named = new ArrayList<WorkPersonDTO>();
            if (row[16] != null) person(number(row[16]), "author", people, personKeys, named);
            Instant asked = null;
            for (var entry : standing.getOrDefault(id, List.of())) {
                person(entry.user(), entry.role(), people, personKeys, named);
                var account = people.get(entry.user());
                if (account != null && Objects.equals(account.accountId(), reader.accountId()))
                    asked = earlier(asked, entry.asked());
            }
            boolean change = Boolean.TRUE.equals(row[8]);
            result.add(new WorkItemRowDTO(
                    Long.toString(id),
                    types.key((String) row[5], (String) row[1]),
                    reference.withItemId(Long.toString(id)),
                    (String) row[6],
                    (String) row[7],
                    labels.getOrDefault(id, List.of()),
                    row[9] == null ? null : number(row[9]).intValue(),
                    change ? (String) row[10] : null,
                    change ? (String) row[11] : null,
                    (String) row[17],
                    named,
                    Objects.requireNonNull(instant(row[12])),
                    instant(row[13]),
                    instant(row[14]),
                    instant(row[15]),
                    null,
                    asked));
        }
        return result;
    }

    private static void person(
            long user, String role, Map<Long, Person> people, Map<Long, String> personKeys, List<WorkPersonDTO> named) {
        var account = people.get(user);
        var key = personKeys.get(user);
        if (account == null || key == null) return;
        var reference = account.reference();
        named.add(new WorkPersonDTO(
                new PersonRefDTO(
                        key,
                        Objects.requireNonNullElse(
                                reference.title(), Objects.requireNonNullElse(reference.nativeLabel(), reference.id())),
                        reference.avatarUrl(),
                        reference),
                role));
    }

    /**
     * The question with the accounts of its people. A name can be hidden or unlinked at any time, so the snapshot that
     * selects the work also decides whose accounts a key names. The key only proposes them.
     */
    private Filter resolved(Admitted reader, Filter filter) {
        var asked = filter.persons();
        if (asked == null) return filter;
        var proposed = new HashSet<>(accounts.linked(reader.workspaceId(), numbers(MEMBER, asked)));
        proposed.addAll(numbers(ACCOUNT, asked));
        var users = new HashSet<Long>();
        keysOf(reader.workspaceId(), people(reader, proposed)).forEach((user, key) -> {
            if (asked.contains(key)) users.add(user);
        });
        return filter.with(users);
    }

    private static Set<Long> numbers(Pattern form, Set<String> keys) {
        return keys.stream()
                .map(form::matcher)
                .filter(Matcher::matches)
                .map(key -> Long.valueOf(key.group(1)))
                .collect(Collectors.toSet());
    }

    /** The accounts behind these users for their keys and facts, which are the same on each connection. */
    private Map<Long, Person> people(Admitted reader, Set<Long> users) {
        return anyConnection(accounts.accounts(
                reader.workspaceId(),
                reader.grants().keySet().stream()
                        .map(Source::connectionId)
                        .distinct()
                        .collect(Collectors.toMap(Function.identity(), ignored -> users))));
    }

    private static Map<Long, Person> anyConnection(Map<Long, Map<Long, Person>> byConnection) {
        var result = new HashMap<Long, Person>();
        byConnection.values().forEach(result::putAll);
        return result;
    }

    private Map<Long, String> keysOf(long workspaceId, Map<Long, Person> people) {
        var standing = keys.standing(workspaceId, people.values());
        var result = new HashMap<Long, String>();
        people.forEach((user, account) -> {
            var key = standing.key(account);
            if (key != null) result.put(user, key);
        });
        return result;
    }

    private Session session() {
        return Objects.requireNonNull(entityManager).unwrap(Session.class);
    }

    private static Long number(Object value) {
        return ((Number) value).longValue();
    }

    private static @Nullable Long rounded(@Nullable Object value) {
        return value == null ? null : Math.round(((Number) value).doubleValue());
    }

    private static @Nullable Instant instant(@Nullable Object value) {
        return switch (value) {
            case null -> null;
            case Instant at -> at;
            case OffsetDateTime at -> at.toInstant();
            case Timestamp at -> at.toInstant();
            default -> throw new IllegalStateException("Not a time: " + value.getClass());
        };
    }

    /** The one text of a question: the list, the count and the groups all end with it. */
    private static final class Statement {
        private final StringBuilder text = new StringBuilder(CONDITIONS);
        private final Map<String, Object> values = new HashMap<>();
        private final Map<String, Long[]> numbers = new HashMap<>();
        private final Map<String, String[]> words = new HashMap<>();
        private final WorkItemQuery query;
        private final boolean period;
        private final boolean changes;

        Statement(Admitted reader, Filter filter) {
            this(reader, filter, true);
        }

        /** @param once whether work of two connections is one item, as everywhere where a person sees it */
        Statement(Admitted reader, Filter filter, boolean once) {
            if (once) text.append(ONCE);
            query = filter.query();
            period = filter.from() != null;
            values.put("workspaceId", reader.workspaceId());
            var connections = new ArrayList<Long>();
            var repositories = new ArrayList<Long>();
            var kinds = new ArrayList<String>();
            var files = new ArrayList<Long>();
            reader.grants()
                    .forEach((source, features) -> KINDS.forEach((feature, kind) -> {
                        if (!features.contains(feature)) return;
                        connections.add(source.connectionId());
                        repositories.add(source.repositoryId());
                        kinds.add(kind);
                        files.add(features.contains(Feature.FILES) ? 1L : 0L);
                    }));
            numbers.put("connections", connections.toArray(Long[]::new));
            numbers.put("repositories", repositories.toArray(Long[]::new));
            numbers.put("files", files.toArray(Long[]::new));
            words.put("kinds", kinds.toArray(String[]::new));
            if (period) {
                values.put("from", Objects.requireNonNull(filter.from()));
                values.put("to", Objects.requireNonNull(filter.to()));
            }
            changes = filter.changes();
            if (changes) text.append(" AND i.kind=").append(PULL);
            if (filter.types() != null) {
                text.append(" AND ").append(TYPE).append("=ANY(CAST(:types AS text[]))");
                words.put("types", filter.types().toArray(String[]::new));
            }
            if (query.has("status")) {
                var statuses = query.all("status");
                // The facts behind an open status cost a search for each item, so closed work is left out first.
                if (!statuses.contains("merged") && !statuses.contains("closed")) text.append(" AND w.state='OPEN'");
                text.append(" AND ").append(STATUS).append("=ANY(CAST(:statuses AS text[]))");
                words.put("statuses", statuses.toArray(String[]::new));
            }
            if (filter.places() != null) {
                text.append(" AND ").append(PLACE).append("=ANY(CAST(:places AS text[]))");
                words.put("places", filter.places().toArray(String[]::new));
            }
            if (filter.persons() != null) {
                var resolved = Objects.requireNonNull(filter.users());
                String users = "=ANY(CAST(:persons AS bigint[]))";
                String author = "w.author_id" + users;
                String assignee =
                        "EXISTS (SELECT 1 FROM issue_assignee pa WHERE pa.issue_id=w.id AND pa.user_id" + users + ")";
                String reviewer =
                        "(EXISTS (SELECT 1 FROM pull_request_requested_reviewers pq WHERE pq.pull_request_id=w.id"
                                + " AND pq.user_id" + users + ") OR EXISTS (SELECT 1 FROM pull_request_review pv"
                                + " WHERE pv.pull_request_id=w.id AND pv.provider_id=w.provider_id AND pv.state IN "
                                + SUBMITTED
                                + " AND pv.author_id" + users + "))";
                text.append(" AND ")
                        .append(
                                switch (query.get("role")) {
                                    case "author" -> author;
                                    case "assignee" -> assignee;
                                    case "reviewer" ->
                                        "((" + reviewer + " AND " + ANSWERED
                                                + ") OR EXISTS (SELECT 1 FROM pull_request_requested_reviewers q"
                                                + " WHERE q.pull_request_id=w.id AND " + ASKED + " AND q.user_id"
                                                + users + "))";
                                    // A submitted review; with a period, one submitted in it. An open request alone is
                                    // none.
                                    case "reviewed" ->
                                        "EXISTS (SELECT 1 FROM pull_request_review pv WHERE pv.pull_request_id=w.id"
                                                + " AND pv.provider_id=w.provider_id AND pv.state IN " + SUBMITTED
                                                + " AND pv.author_id" + users
                                                + (period ? " AND pv.submitted_at>=:from AND pv.submitted_at<:to" : "")
                                                + ")";
                                    case null, default -> "(" + author + " OR " + assignee + " OR " + reviewer + ")";
                                });
                numbers.put("persons", resolved.toArray(Long[]::new));
            }
            switch (query.get("stage")) {
                case "opened" -> {
                    if (period) text.append(" AND w.created_at>=:from AND w.created_at<:to");
                }
                case "review" -> {
                    if (period)
                        // The time of a request never selects the work of a person: ADR 0202 rule 3.
                        text.append(
                                        " AND ("
                                                + (filter.personal()
                                                        ? ""
                                                        : "EXISTS (SELECT 1 FROM pull_request_requested_reviewers q"
                                                                + " WHERE q.pull_request_id=w.id AND q.requested_at>=:from"
                                                                + " AND q.requested_at<:to) OR ")
                                                + "EXISTS (SELECT 1 FROM pull_request_review v WHERE v.pull_request_id=w.id"
                                                + " AND v.provider_id=w.provider_id AND v.author_id<>w.author_id AND v.state IN ")
                                .append(SUBMITTED)
                                .append(" AND v.submitted_at>=:from AND v.submitted_at<:to))");
                    else
                        text.append(" AND ")
                                .append(OPEN)
                                .append(" AND (EXISTS (SELECT 1 FROM pull_request_requested_reviewers q"
                                        + " WHERE q.pull_request_id=w.id) OR EXISTS (SELECT 1 FROM pull_request_review v"
                                        + " WHERE v.pull_request_id=w.id AND v.provider_id=w.provider_id"
                                        + " AND v.author_id<>w.author_id AND v.state IN ")
                                .append(SUBMITTED)
                                .append("))");
                }
                case "merged" -> {
                    text.append(" AND ").append(MERGED);
                    if (period) text.append(" AND w.merged_at>=:from AND w.merged_at<:to");
                }
                case null, default -> {
                    // Without a stage a period selects the work that existed in it and changed since it began.
                    if (period)
                        text.append(" AND w.created_at<:to AND ").append(LAST).append(">=:from");
                }
            }
            switch (query.get("measure")) {
                case "first-review" -> text.append(" AND ").append(FIRST_REVIEW).append(" IS NOT NULL");
                case "merge" -> text.append(" AND w.merged_at IS NOT NULL");
                case null, default -> {}
            }
        }

        /** @param join one more join, or an empty text */
        String text(String join) {
            return JOINS + join + text;
        }

        /** The time that a period of this question compares; a day groups by it. */
        String moment() {
            return "merged".equals(query.get("stage")) ? "w.merged_at" : "w.created_at";
        }

        NativeQuery<Object[]> query(Session session, String sql) {
            var result = session.createNativeQuery(sql, Object[].class).setProperties(values);
            numbers.forEach((name, value) -> result.setParameter(name, value, Long[].class));
            words.forEach((name, value) -> result.setParameter(name, value, String[].class));
            return result;
        }

        List<Latest> latest(Session session) {
            var sql = "SELECT i.id," + LAST + " " + text("") + " ORDER BY 2 DESC,1 DESC LIMIT " + LATEST;
            return query(session, sql).getResultList().stream()
                    .map(row -> new Latest(number(row[0]), Objects.requireNonNull(instant(row[1]))))
                    .toList();
        }

        /** Whether the reader may read a repository that can hold the asked work, also if it holds none now. */
        boolean offered(Session session) {
            var sql = "SELECT count(*) FROM " + READABLE + " JOIN repository r ON r.id=readable.repository_id"
                    + " JOIN identity_provider_view provider ON provider.id=r.provider_id"
                    + " WHERE (CAST(:types AS text[]) IS NULL OR (provider.type||':'||readable.kind)=ANY(CAST(:types AS text[])))"
                    + " AND (NOT :changes OR readable.kind=" + PULL + ")"
                    + " AND (CAST(:places AS text[]) IS NULL OR " + PLACE + "=ANY(CAST(:places AS text[])))"
                    + " AND EXISTS (SELECT 1 FROM " + ScmItemQueryRepository.ACTIVE_MONITORS
                    + " monitor WHERE monitor.workspace_id=:workspaceId"
                    + " AND monitor.connection_id=readable.connection_id AND monitor.provider_id=r.provider_id"
                    + " AND monitor.native_id=r.native_id AND monitor.name_with_owner=r.name_with_owner)";
            var asked = session.createNativeQuery(sql, Long.class)
                    .setParameter("workspaceId", values.get("workspaceId"))
                    .setParameter("changes", changes)
                    .setParameter("types", words.get("types"), String[].class)
                    .setParameter("places", words.get("places"), String[].class)
                    .setParameter("kinds", words.get("kinds"), String[].class);
            for (var name : List.of("connections", "repositories", "files"))
                asked.setParameter(name, numbers.get(name), Long[].class);
            return asked.getSingleResult() > 0;
        }

        int count(Session session) {
            return number(span(session)[0]).intValue();
        }

        /** The number of the items, their earliest opening and their latest recorded change. */
        Object[] span(Session session) {
            return query(session, "SELECT count(*),min(w.created_at),max(" + LAST + ") " + text(""))
                    .getSingleResult();
        }
    }
}
