package de.tum.cit.aet.hephaestus.context.queries.activity.overview;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ReadableItems;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemReferences;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.place.ScmPlaces;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.place.ToolPlaces;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PlaceReader.Person;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess.Source;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.dto.WorkItemRowDTO;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.dto.WorkItemRowDTO.PersonRefDTO;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.dto.WorkItemRowDTO.WorkPersonDTO;
import de.tum.cit.aet.hephaestus.context.queries.people.PersonKeys;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.TimeIdCursor;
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
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import lombok.RequiredArgsConstructor;
import org.hibernate.Session;
import org.hibernate.query.NativeQuery;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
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
class WorkItemRowRepository {
    static final int GROUPS = 500;
    private static final String CHANGES = " IN ('github.pull_request','gitlab.merge_request')";
    private static final String LAST = "w.changed_at";
    private static final String MERGED = "w.status='merged'";
    // The checks belong to the code: a reader without the files does not learn their result. Only a failure is read
    // here: while a run waits for an approval, a stored failure still holds, and no list calls the checks passed.
    private static final String CHECKS = "(CASE WHEN " + ReadableItems.FILES + " THEN w.checks END)";
    /** Failed checks come before everything that open work can wait for, except its author. */
    private static final String STATUS = "(CASE WHEN w.status IN ('review','merge','open') AND " + CHECKS
            + "='FAILURE' THEN 'failed' WHEN w.status='no_reply' THEN 'open' ELSE w.status END)";

    private static final String TYPE = "(i.source_tool||':'||i.kind)";
    /** The repository or project of the work, with its tool: both tools can give it the same number. */
    private static final String PLACE = "(place.source_tool||':'||place.id)";

    /**
     * The repository is one of those of the chosen teams or groups. No two tools give a repository the same number, but
     * something that is no repository can have it.
     */
    private static final String OF_TEAMS = "place.id=ANY(CAST(:%s AS bigint[]))";

    static final int LATEST = 3;
    private static final String PEOPLE = " FROM " + ReadableItems.PARTICIPANTS + " p WHERE true";
    /**
     * The requests to a team, which the tool gave. Two tools can give their work the same number, but not their
     * repositories.
     */
    private static final String ASKED = "unnest(CAST(:askedRepositories AS bigint[]),CAST(:askedWork AS bigint[]))";
    /** Open work that asks a team of these people, that is not theirs and that does not ask them by name. */
    private static final String TEAM_REQUESTS =
            " AND i.kind" + CHANGES + " AND w.status NOT IN ('draft','merged','closed')"
                    + " AND EXISTS (SELECT 1 FROM " + ASKED + " AS asked(repository,work)"
                    + " WHERE asked.repository=w.repository_id AND asked.work=w.id)"
                    + " AND NOT EXISTS (SELECT 1" + PEOPLE + " AND p.role IN ('AUTHOR','REQUESTED','REVIEWER')"
                    + " AND p.user_id=ANY(CAST(:persons AS bigint[])))";

    /** The submitted reviews by somebody else than the author. If the author is not known, nobody can say that. */
    private static final String REVIEWS =
            " FROM " + ReadableItems.PARTICIPANTS + " v WHERE w.author_id<>v.user_id AND v.role='REVIEWED'";
    /** The first code review by another person. An automated account is no person. */
    private static final String FIRST_REVIEW = "(SELECT min(v.since)" + REVIEWS
            + " AND EXISTS (SELECT 1 FROM provider_user a WHERE a.id=v.user_id AND a.type='USER')"
            + " AND NOT EXISTS (SELECT 1 FROM activity_automation machine"
            + " WHERE machine.workspace_id=i.workspace_id AND machine.user_id=v.user_id))";

    private static final Map<String, String> GROUP = Map.of("type", TYPE, "status", STATUS);

    private final RepositoryReadAccess access;
    private final ScmItemReferences references;
    private final WorkItemPeople people;
    private final WorkTeams teams;
    private final ScmPlaces places;
    private final WorkTypes types;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    /**
     * A question with its keys resolved for one reader.
     *
     * @param types the asked types as {@link WorkTypes.Type#code()}; null if no type was asked
     * @param persons the keys of the asked people; null if no person was asked
     * @param users the stored accounts behind {@code persons}, resolved with the rows; null before that
     * @param teams the teams and groups that the question names, resolved in the same way; null if it names none
     * @param found the stored accounts of the people whose name has the searched words, resolved in the same way
     * @param from the start of the period, included; null if the question has no period
     * @param to the end of the period, excluded
     * @param personal whether the answer is about people, by a filter or by its groups
     * @param changes whether the answer holds only pull and merge requests
     */
    record Filter(
            WorkItemQuery query,
            @Nullable Set<String> types,
            @Nullable Set<String> persons,
            @Nullable Set<Long> users,
            @Nullable Set<Long> found,
            WorkTeams.@Nullable Chosen teams,
            @Nullable Instant from,
            @Nullable Instant to,
            boolean personal,
            boolean changes) {
        private static final Filter ALL =
                new Filter(new WorkItemQuery(new TreeMap<>()), null, null, null, null, null, null, null, false, false);

        Filter with(WorkItemQuery other) {
            return new Filter(other, types, persons, users, found, teams, from, to, personal, changes);
        }

        Filter withTeams(WorkTeams.Chosen other) {
            return new Filter(query, types, persons, users, found, other, from, to, personal, changes);
        }

        /** The same people as in a question whose accounts are resolved. */
        Filter withPeopleOf(Filter resolved) {
            return new Filter(
                    query,
                    types,
                    persons,
                    resolved.users(),
                    resolved.found(),
                    resolved.teams(),
                    from,
                    to,
                    personal,
                    changes);
        }
    }

    /**
     * What one reader may open, read once for all questions of one answer. It holds only in the transaction that read
     * it: later the reader may have lost access.
     */
    record Admitted(long workspaceId, long accountId, Map<Source, Set<Feature>> grants) {}

    /** @param stored where each item lies in the tables of its tool, by the id of its row */
    record Listed(List<WorkItemRowDTO> content, @Nullable TimeIdCursor next, Map<String, Stored> stored) {}

    /** @param files whether the reader may read the files of the work too */
    record Stored(long sourceId, boolean files) {}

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
            boolean automated,
            @Nullable PersonRefDTO person) {}

    record Latest(long itemId, Instant at) {}

    /** @param total null if the reader may read no repository with the asked kind of work: that is not zero */
    record Counted(@Nullable Integer total, @Nullable Integer before, List<Group> groups, boolean more) {}

    record Measured(
            Map<String, String> by,
            int count,
            @Nullable Long lower,
            @Nullable Long median,
            @Nullable Long upper) {}

    private static final String ROW = "SELECT i.id,i.kind,w.id,place.item_id,"
            + "place.connection_id,i.source_tool,"
            + STATUS + ",w.created_at," + LAST + "," + ReadableItems.FILES + " ";
    // Where ROW has these columns. The first six are the reference of the item.
    private static final int ROW_STATUS = 6;
    private static final int ROW_OPENED = 7;
    private static final int ROW_CHANGED = 8;
    private static final int ROW_FILES = 9;

    private Admitted admit(long workspaceId, long accountId) {
        return new Admitted(workspaceId, accountId, access.features(workspaceId, accountId));
    }

    /** The rows of these items that the reader may open, by item. */
    public Map<Long, WorkItemRowDTO> rows(long workspaceId, long accountId, Collection<Long> itemIds) {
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

    /** A hidden team still asks its members, but nobody is told its name. */
    private List<WorkItemRowDTO> withTeams(Admitted reader, Statement asked, List<WorkItemRowDTO> content) {
        var shown = places.namedOnWork(reader.workspaceId(), reader.accountId());
        // By the team: two connections can reach the same one.
        var names = new HashMap<String, Map<Long, String>>();
        // The tool gave the requests by the name of the team, and the position keeps that order.
        for (var row : session()
                .createNativeQuery(
                        "SELECT i.id,asked.position " + ReadableItems.NATIVE_WORK
                                + " JOIN " + ASKED + " WITH ORDINALITY AS asked(repository,work,position)"
                                + " ON asked.repository=w.repository_id AND asked.work=w.id"
                                + " WHERE i.workspace_id=:workspaceId AND i.id=ANY(CAST(:items AS bigint[]))"
                                + " AND i.kind" + CHANGES + " ORDER BY asked.position",
                        Object[].class)
                .setParameter("workspaceId", asked.values.get("workspaceId"))
                .setParameter("askedRepositories", asked.numbers.get("askedRepositories"), Long[].class)
                .setParameter("askedWork", asked.numbers.get("askedWork"), Long[].class)
                .setParameter(
                        "items",
                        content.stream().map(row -> Long.valueOf(row.id())).toArray(Long[]::new),
                        Long[].class)
                .getResultList()) {
            var request = asked.requests.get(Math.toIntExact(number(row[1]) - 1));
            if (request.connectionId() != null
                    && shown.getOrDefault(request.connectionId(), Set.of()).contains(request.teamId()))
                names.computeIfAbsent(String.valueOf(row[0]), ignored -> new LinkedHashMap<>())
                        .putIfAbsent(request.teamId(), request.team());
        }
        return content.stream()
                .map(row -> row.withRequestedTeams(
                        List.copyOf(names.getOrDefault(row.id(), Map.of()).values())))
                .toList();
    }

    private static ItemRef ref(long workspaceId, Object[] row) {
        return new ItemRef(workspaceId, number(row[0]), new ItemKind((String) row[1]), number(row[4]));
    }

    /** @param oldestFirst by opening, oldest first; otherwise by the latest recorded change, newest first */
    public Listed page(
            long workspaceId,
            long accountId,
            Filter filter,
            boolean oldestFirst,
            @Nullable TimeIdCursor after,
            int size) {
        return page(admit(workspaceId, accountId), filter, oldestFirst, after, size);
    }

    private Listed page(Admitted reader, Filter filter, boolean oldestFirst, @Nullable TimeIdCursor after, int size) {
        var statement = new Statement(reader, resolved(reader, filter));
        var rows = statement.first(session(), oldestFirst, after, size + 1);
        boolean more = rows.size() > size;
        if (more) rows = rows.subList(0, size);
        var content = items(reader, rows);
        if (filter.query().ofTeamRequests()) content = withTeams(reader, statement, content);
        TimeIdCursor next = null;
        if (more) {
            var last = rows.getLast();
            next = new TimeIdCursor(
                    Objects.requireNonNull(instant(last[oldestFirst ? ROW_OPENED : ROW_CHANGED])), number(last[0]));
        }
        return new Listed(
                content,
                next,
                rows.stream()
                        .collect(Collectors.toMap(
                                row -> String.valueOf(row[0]),
                                row -> new Stored(number(row[2]), Boolean.TRUE.equals(row[ROW_FILES])))));
    }

    /**
     * @param previous the same question for the period before; null if the question has no such period
     * @param by keys of {@link #GROUP}, {@code day}, {@code stage} or {@code person}; the service checked them
     */
    public Counted counts(long workspaceId, long accountId, Filter filter, @Nullable Filter previous, List<String> by) {
        return counts(admit(workspaceId, accountId), filter, previous, by);
    }

    private Counted counts(Admitted reader, Filter asked, @Nullable Filter before, List<String> by) {
        var filter = resolved(reader, asked);
        // Both periods ask for the same people.
        var previous = before == null ? null : before.withPeopleOf(filter);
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
                        false,
                        null));
            }
            return new Counted(total, earlierTotal, groups, false);
        }
        var expressions = new ArrayList<String>();
        String join = "";
        Map<String, Boolean> automated = Map.of();
        var named = new HashMap<String, PersonRefDTO>();
        if (by.contains("person")) {
            var role =
                    involved(Objects.requireNonNullElse(filter.query().get("role"), "author"), filter.from() != null);
            var accounts = people.of(reader, users(statement, role));
            var keys = people.keysOf(reader, accounts);
            var users = List.copyOf(keys.keySet());
            automated = users.stream()
                    .collect(Collectors.toMap(
                            keys::get,
                            user -> Objects.requireNonNull(accounts.get(user)).automated(),
                            Boolean::logicalAnd));
            users.stream()
                    .sorted()
                    .forEach(user -> named.computeIfAbsent(
                            keys.get(user),
                            key -> WorkItemPeople.ref(key, Objects.requireNonNull(accounts.get(user)))));
            // Only people whom the reader may see are joined, and two accounts of one member are one person.
            statement.numbers.put("users", users.toArray(Long[]::new));
            statement.words.put("keys", users.stream().map(keys::get).toArray(String[]::new));
            join = " JOIN LATERAL (SELECT DISTINCT named.person FROM (SELECT p.user_id" + PEOPLE + role + ") involved"
                    + " JOIN unnest(CAST(:users AS bigint[]),CAST(:keys AS text[])) AS named(user_id,person)"
                    + " ON named.user_id=involved.user_id) acting ON true";
        }
        for (var key : by) {
            String expression = switch (key) {
                case "day" -> "to_char(" + statement.moment() + " AT TIME ZONE 'UTC','YYYY-MM-DD')";
                // A week begins on Monday.
                case "week" -> "to_char(date_trunc('week'," + statement.moment() + " AT TIME ZONE 'UTC'),'YYYY-MM-DD')";
                case "person" -> "acting.person";
                case "repository", "project" -> "CAST(place.id AS text)";
                default -> Objects.requireNonNull(GROUP.get(key));
            };
            expressions.add(expression);
        }
        var positions =
                IntStream.rangeClosed(1, by.size()).mapToObj(Integer::toString).collect(Collectors.joining(","));
        int person = by.indexOf("person");
        var sql = "SELECT " + String.join(",", expressions) + ",count(*),min(w.created_at) " + statement.text(join)
                + " GROUP BY " + positions + " ORDER BY "
                // The reader, then everybody by their latest work: a number never orders people (ADR 0202 rule 3).
                + (person >= 0 ? "acting.person=ANY(CAST(:self AS text[])) DESC,max(" + LAST + ")" : "count(*)")
                + " DESC," + positions + (asked.query().tool() == null ? " LIMIT " + (GROUPS + 1) : "");
        Map<List<Object>, List<Latest>> latest =
                asked.query().tool() != null && by.size() > 1 ? Map.of() : latest(statement, expressions, join);
        if (person >= 0) statement.words.put("self", new String[] {PersonKeys.ofMember(reader.accountId())});
        var rows = statement.query(session(), sql).getResultList();
        boolean more = asked.query().tool() == null && rows.size() > GROUPS;
        if (more) rows = rows.subList(0, GROUPS);
        var groups = new ArrayList<Group>();
        for (var row : rows) {
            var value = new TreeMap<String, String>();
            for (int index = 0; index < by.size(); index++) value.put(by.get(index), (String) row[index]);
            groups.add(new Group(
                    value,
                    number(row[by.size()]).intValue(),
                    null,
                    // How long work waits for one person is no number to show (ADR 0202 rule 3).
                    person >= 0 ? null : instant(row[by.size() + 1]),
                    latest.getOrDefault(Arrays.asList(Arrays.copyOf(row, by.size())), List.of()),
                    person >= 0 && Boolean.TRUE.equals(automated.get((String) row[person])),
                    person >= 0 ? named.get((String) row[person]) : null));
        }
        return new Counted(total, earlierTotal, groups, more);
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
    public List<Measured> durations(long workspaceId, long accountId, Filter filter, List<String> by) {
        var reader = admit(workspaceId, accountId);
        var statement = new Statement(reader, filter);
        if (!statement.offered(session())) return List.of();
        String end = "merge".equals(filter.query().get("measure")) ? "w.closed_at" : FIRST_REVIEW;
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

    /** Whether the reader may read a repository in the places of the question that can hold work of this type. */
    public boolean offered(long workspaceId, long accountId, String type, WorkItemQuery query) {
        var reader = admit(workspaceId, accountId);
        return new Statement(reader, resolved(reader, inPlaces(query, Set.of(type)))).offered(session());
    }

    /** Whether the reader may read a repository in the places of the question, whatever work it can hold. */
    public boolean readable(long workspaceId, long accountId, WorkItemQuery query) {
        var reader = admit(workspaceId, accountId);
        return new Statement(reader, resolved(reader, inPlaces(query, null))).offered(session());
    }

    /** Only the places of a question. The other keys of activity are of its events, and not of stored work. */
    private static Filter inPlaces(WorkItemQuery query, @Nullable Set<String> types) {
        return new Filter(query.onlyPlaces(), types, null, null, null, null, null, null, false, false);
    }

    /**
     * The work in the places of a question about activity.
     *
     * @param items the work in its repositories, projects and groups
     * @param ofTeams the work in the repositories of its teams: what a member of them did there counts
     * @param members the keys of these members
     */
    public record Placed(Set<Long> items, Set<Long> ofTeams, Set<String> members) {
        boolean holds(long itemId, @Nullable String person) {
            return items.contains(itemId) || (person != null && members.contains(person) && ofTeams.contains(itemId));
        }
    }

    /** Which of these items are in the places of the question, by the same text as a list of stored work. */
    public Placed placed(long workspaceId, long accountId, WorkItemQuery query, Collection<Long> itemIds) {
        var reader = admit(workspaceId, accountId);
        var filter = resolved(reader, inPlaces(query, null));
        var chosen = filter.teams();
        if (chosen == null) return new Placed(among(reader, filter, itemIds), Set.of(), Set.of());
        return new Placed(
                among(reader, filter.withTeams(chosen.onlyGroups()), itemIds),
                among(reader, filter.withTeams(chosen.onlyRepositoriesOfTeams()), itemIds),
                chosen.keys());
    }

    private Set<Long> among(Admitted reader, Filter filter, Collection<Long> itemIds) {
        var statement = new Statement(reader, filter);
        statement.numbers.put("items", itemIds.toArray(Long[]::new));
        return Set.copyOf(statement
                .query(
                        session(),
                        "SELECT i.id " + statement.text("") + " AND i.id=ANY(CAST(:items AS bigint[]))",
                        Long.class)
                .getResultList());
    }

    /**
     * What a person {@code p} of the item must be. Without a role every one counts.
     *
     * @param period whether the question has one: then a review counts if it was submitted in it
     */
    private static String involved(@Nullable String role, boolean period) {
        return switch (role) {
            case "author" -> " AND p.role='AUTHOR'";
            case "assignee" -> " AND p.role='ASSIGNEE'";
            // An open request alone is no review.
            case "reviewed" -> " AND p.role='REVIEWED'" + (period ? " AND p.since>=:from AND p.since<:to" : "");
            // While work waits for a review, its reviewers are the people who are still asked, and not who reviewed.
            case "reviewer" ->
                " AND (p.role='REQUESTED' OR (p.role IN ('REVIEWER','REVIEWED') AND " + STATUS + "<>'review'))";
            case null, default -> "";
        };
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
        }
        var items = ids.toArray(Long[]::new);
        // ADR 0202 rule 3: how long a review is asked for is told to the person who is asked, and to nobody about them.
        record Standing(long user, String role, @Nullable Instant asked) {}
        var standing = new HashMap<Long, List<Standing>>();
        for (var row : session()
                .createNativeQuery(
                        """
                    SELECT i.id,CASE p.role WHEN 'AUTHOR' THEN 'author' WHEN 'ASSIGNEE' THEN 'assignee' ELSE 'reviewer' END,
                        p.user_id,p.since
                    """ + ReadableItems.NATIVE_WORK + " CROSS JOIN " + ReadableItems.PARTICIPANTS + """
                     p WHERE i.workspace_id=:workspaceId AND i.id=ANY(CAST(:items AS bigint[]))
                      AND p.role<>'REVIEWED'
                    ORDER BY CASE p.role WHEN 'AUTHOR' THEN 1 WHEN 'ASSIGNEE' THEN 2 ELSE 3 END,p.user_id
                    """,
                        Object[].class)
                .setParameter("workspaceId", workspaceId)
                .setParameter("items", items, Long[].class)
                .getResultList()) {
            standing.computeIfAbsent(number(row[0]), ignored -> new ArrayList<>())
                    .add(new Standing(number(row[2]), (String) row[1], instant(row[3])));
            users.computeIfAbsent(Objects.requireNonNull(connections.get(number(row[0]))), ignored -> new HashSet<>())
                    .add(number(row[2]));
        }
        var peopleByConnection = people.byConnection(reader, users);
        var personKeys = people.keysOf(reader, WorkItemPeople.anyConnection(peopleByConnection));
        var previews = references.preview(workspaceId, reader.accountId(), refs);
        var result = new ArrayList<WorkItemRowDTO>();
        for (var row : rows) {
            long id = number(row[0]);
            var preview = previews.get(id);
            // The statement asks what the reference asks, so this holds unless a row changed its shape between them.
            if (preview == null || !(preview.reference() instanceof ProviderReference.Visible reference))
                throw new IllegalStateException("A listed work item has no reference");
            var known = peopleByConnection.getOrDefault(number(row[4]), Map.of());
            var named = new ArrayList<WorkPersonDTO>();
            Instant asked = null;
            for (var entry : standing.getOrDefault(id, List.of())) {
                person(entry.user(), entry.role(), known, personKeys, named);
                var account = known.get(entry.user());
                if (account != null && Objects.equals(account.accountId(), reader.accountId()))
                    asked = earlier(asked, entry.asked());
            }
            result.add(new WorkItemRowDTO(
                    Long.toString(id),
                    types.key((String) row[5], (String) row[1]),
                    reference.withItemId(Long.toString(id)),
                    (String) row[ROW_STATUS],
                    named,
                    Objects.requireNonNull(instant(row[ROW_OPENED])),
                    instant(row[ROW_CHANGED]),
                    null,
                    asked,
                    null));
        }
        return result;
    }

    private static void person(
            long user, String role, Map<Long, Person> known, Map<Long, String> personKeys, List<WorkPersonDTO> named) {
        var account = known.get(user);
        var key = personKeys.get(user);
        if (account == null || key == null) return;
        named.add(new WorkPersonDTO(WorkItemPeople.ref(key, account), role));
    }

    /** The question with the accounts of its people. */
    private Filter resolved(Admitted reader, Filter filter) {
        var asked = filter.persons();
        var search = filter.query().get("q");
        return new Filter(
                filter.query(),
                filter.types(),
                asked,
                asked == null ? null : people.users(reader, asked),
                search == null
                        ? null
                        : people.named(reader, users(new Statement(reader, Filter.ALL), ""), words(search)),
                filter.query().has("team") || filter.query().has("group") ? teams.chosen(reader, filter.query()) : null,
                filter.from(),
                filter.to(),
                filter.personal(),
                filter.changes());
    }

    /** @param role what they must be, as {@link #involved} says it */
    private Set<Long> users(Statement statement, String role) {
        var sql = "SELECT DISTINCT involved.user_id "
                + statement.text(" JOIN LATERAL (SELECT p.user_id" + PEOPLE + role + ") involved ON true");
        return Set.copyOf(statement.query(session(), sql, Long.class).getResultList());
    }

    private static String words(String search) {
        return search.strip().toLowerCase(Locale.ROOT);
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
    private final class Statement {
        private final StringBuilder text = new StringBuilder(ReadableItems.CONDITIONS);
        private final Map<String, Object> values = new HashMap<>();
        private final Map<String, Long[]> numbers = new HashMap<>();
        private final Map<String, String[]> words = new HashMap<>();
        /** The requests to teams that the question is about, in the order of their arrays in {@link #numbers}. */
        private List<ToolPlaces.TeamRequest> requests = List.of();

        private final WorkItemQuery query;
        private final boolean period;
        private final boolean changes;

        Statement(Admitted reader, Filter filter) {
            query = filter.query();
            period = filter.from() != null;
            values.put("workspaceId", reader.workspaceId());
            var grants = ReadableItems.Grants.of(reader.grants());
            numbers.putAll(grants.numbers());
            if (period) {
                values.put("from", Objects.requireNonNull(filter.from()));
                values.put("to", Objects.requireNonNull(filter.to()));
            }
            changes = filter.changes();
            if (changes) text.append(" AND i.kind").append(CHANGES);
            if (filter.types() != null) {
                text.append(" AND ").append(TYPE).append("=ANY(CAST(:types AS text[]))");
                words.put("types", filter.types().toArray(String[]::new));
            }
            var places = types.places(query);
            if (places.length > 0) {
                text.append(" AND ").append(PLACE).append("=ANY(CAST(:places AS text[]))");
                words.put("places", places);
            }
            own(ToolWork::places, text);
            own(ToolWork::facts, text);
            var chosen = filter.teams();
            if (chosen != null) {
                text.append(" AND (")
                        .append(OF_TEAMS.formatted("groups"))
                        .append(" OR (")
                        .append(OF_TEAMS.formatted("teams"));
                if (chosen.members() != null) {
                    text.append(" AND EXISTS (SELECT 1")
                            .append(PEOPLE)
                            .append(" AND p.user_id=ANY(CAST(:members AS bigint[])))");
                    numbers.put("members", chosen.members().toArray(Long[]::new));
                }
                text.append("))");
                numbers.put("teams", chosen.teams().toArray(Long[]::new));
                numbers.put("groups", chosen.groups().toArray(Long[]::new));
            }
            if (query.has("status")) {
                var statuses = query.all("status");
                text.append(" AND ").append(STATUS).append("=ANY(CAST(:statuses AS text[]))");
                words.put("statuses", statuses.toArray(String[]::new));
            }
            if (filter.persons() != null) {
                var resolved = Objects.requireNonNull(filter.users());
                if (query.ofTeamRequests()) {
                    requests = WorkItemRowRepository.this.places.teamRequests(reader.workspaceId(), resolved);
                    text.append(TEAM_REQUESTS);
                    numbers.put(
                            "askedRepositories",
                            requests.stream()
                                    .map(ToolPlaces.TeamRequest::repositoryId)
                                    .toArray(Long[]::new));
                    numbers.put(
                            "askedWork",
                            requests.stream()
                                    .map(ToolPlaces.TeamRequest::workId)
                                    .toArray(Long[]::new));
                } else
                    text.append(" AND EXISTS (SELECT 1")
                            .append(PEOPLE)
                            .append(" AND p.user_id=ANY(CAST(:persons AS bigint[]))")
                            .append(involved(query.get("role"), period))
                            .append(")");
                numbers.put("persons", resolved.toArray(Long[]::new));
            }
            var search = query.get("q");
            if (search != null) {
                text.append(" AND (position(CAST(:search AS text) IN lower(w.title))>0"
                                + " OR position(CAST(:search AS text) IN lower(place.path||w.reference))>0"
                                + " OR EXISTS (SELECT 1")
                        .append(PEOPLE)
                        .append(" AND p.user_id=ANY(CAST(:found AS bigint[]))))");
                values.put("search", words(search));
                numbers.put("found", Objects.requireNonNull(filter.found()).toArray(Long[]::new));
            }
            switch (query.get("stage")) {
                case "opened" -> {
                    if (period) text.append(" AND w.created_at>=:from AND w.created_at<:to");
                }
                case "review" -> {
                    // The time of a request never selects the work of a person: ADR 0202 rule 3.
                    String asked = period
                            ? filter.personal() ? null : " AND p.role='REQUESTED' AND p.since>=:from AND p.since<:to"
                            : " AND p.role IN ('REQUESTED','REVIEWER')";
                    if (!period) text.append(" AND w.status NOT IN ('draft','merged','closed')");
                    text.append(" AND (");
                    if (asked != null)
                        text.append("EXISTS (SELECT 1")
                                .append(PEOPLE)
                                .append(asked)
                                .append(") OR ");
                    text.append("EXISTS (SELECT 1").append(REVIEWS);
                    if (period) text.append(" AND v.since>=:from AND v.since<:to");
                    text.append("))");
                }
                case "merged" -> {
                    text.append(" AND ").append(MERGED);
                    if (period) text.append(" AND w.closed_at>=:from AND w.closed_at<:to");
                }
                case null, default -> {
                    // Without a stage a period selects the work that existed in it and changed since it began.
                    if (period)
                        text.append(" AND w.created_at<:to AND ").append(LAST).append(">=:from");
                }
            }
            switch (query.get("measure")) {
                case "first-review" -> text.append(" AND ").append(FIRST_REVIEW).append(" IS NOT NULL");
                case "merge" -> text.append(" AND ").append(MERGED).append(" AND w.closed_at IS NOT NULL");
                case null, default -> {}
            }
        }

        /** Adds the conditions of the filters that only the asking tool has. */
        private void own(Function<ToolWork, Map<String, String>> conditions, StringBuilder target) {
            if (query.tool() == null) return;
            conditions.apply(query.tool()).forEach((key, condition) -> {
                if (!query.has(key)) return;
                target.append(" AND (").append(condition).append(")");
                words.put(key, query.all(key).toArray(String[]::new));
            });
        }

        /** @param join one more join, or an empty text */
        String text(String join) {
            return ReadableItems.JOINS + join + text;
        }

        /**
         * The first rows in the order of a list. Each repository gives its own first rows, which an index has in this
         * order. So a page does not read and sort all work that the reader may open.
         */
        List<Object[]> first(Session session, boolean oldestFirst, @Nullable TimeIdCursor after, int limit) {
            String time = oldestFirst ? "w.created_at" : LAST;
            String direction = oldestFirst ? "" : " DESC";
            var sql = new StringBuilder("SELECT listed.* FROM ")
                    .append(ReadableItems.REPOSITORIES)
                    .append(" CROSS JOIN LATERAL (")
                    .append(ROW)
                    .append(" FROM ")
                    .append(ReadableItems.ITEMS)
                    .append(text);
            if (after != null) {
                // The first comparison alone starts the index at the right place.
                sql.append(
                        oldestFirst
                                ? " AND w.created_at>=:afterAt AND (w.created_at,i.id)>(:afterAt,:afterId)"
                                : " AND " + LAST + "<=:afterAt AND (" + LAST + ",i.id)<(:afterAt,:afterId)");
                values.put("afterAt", after.at());
                values.put("afterId", after.id());
            }
            sql.append(" ORDER BY " + time + direction + ",i.id" + direction + " LIMIT :limit) listed ORDER BY ")
                    .append((oldestFirst ? ROW_OPENED : ROW_CHANGED) + 1)
                    .append(direction)
                    .append(",1")
                    .append(direction)
                    .append(" LIMIT :limit");
            values.put("limit", limit);
            return query(session, sql.toString()).getResultList();
        }

        /** The time that a period of this question compares; a day groups by it. */
        String moment() {
            return "merged".equals(query.get("stage")) ? "w.closed_at" : "w.created_at";
        }

        NativeQuery<Object[]> query(Session session, String sql) {
            return query(session, sql, Object[].class);
        }

        <T> NativeQuery<T> query(Session session, String sql, Class<T> type) {
            var result = session.createNativeQuery(sql, type).setProperties(values);
            numbers.forEach((name, value) -> result.setParameter(name, value, Long[].class));
            words.forEach((name, value) -> result.setParameter(name, value, String[].class));
            return result;
        }

        List<Latest> latest(Session session) {
            return first(session, false, null, LATEST).stream()
                    .map(row -> new Latest(number(row[0]), Objects.requireNonNull(instant(row[ROW_CHANGED]))))
                    .toList();
        }

        /** Whether the reader may read a repository that can hold the asked work, also if it holds none now. */
        boolean offered(Session session) {
            var ofTool = new StringBuilder();
            own(ToolWork::places, ofTool);
            var sql = "SELECT count(*) FROM " + ReadableItems.REPOSITORIES
                    + " JOIN LATERAL (VALUES (CASE place.kind WHEN 'github.repository' THEN 'github.issue' ELSE 'gitlab.work_item' END,place.issues),"
                    + "(CASE place.kind WHEN 'github.repository' THEN 'github.pull_request' ELSE 'gitlab.merge_request' END,place.changes)) AS granted(kind,level) ON granted.level>0"
                    + " WHERE (CAST(:types AS text[]) IS NULL"
                    + " OR (place.source_tool||':'||granted.kind)=ANY(CAST(:types AS text[])))"
                    + " AND (CAST(:places AS text[]) IS NULL OR " + PLACE + "=ANY(CAST(:places AS text[])))"
                    + " AND (CAST(:teams AS bigint[]) IS NULL OR " + OF_TEAMS.formatted("teams")
                    + " OR " + OF_TEAMS.formatted("groups") + ")"
                    + " AND (NOT :onlyChanges OR granted.kind" + CHANGES + ")"
                    // Without the files it is not known that the checks failed, so that is not zero.
                    + " AND (NOT :checks OR granted.level=2)" + ofTool;
            var asked = session.createNativeQuery(sql, Long.class)
                    .setParameter("workspaceId", values.get("workspaceId"))
                    .setParameter("onlyChanges", changes)
                    .setParameter("checks", query.all("status").equals(List.of("failed")))
                    .setParameter("types", words.get("types"), String[].class)
                    .setParameter("places", words.get("places"), String[].class);
            for (var name : List.of("connections", "repositories", "issues", "changes", "teams", "groups"))
                asked.setParameter(name, numbers.get(name), Long[].class);
            if (query.tool() != null)
                for (var name : query.tool().places().keySet())
                    if (query.has(name)) asked.setParameter(name, words.get(name), String[].class);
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
