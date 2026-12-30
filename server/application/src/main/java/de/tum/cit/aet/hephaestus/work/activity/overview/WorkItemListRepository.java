package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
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
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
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
class WorkItemListRepository {
    static final int GROUPS = 500;
    private static final String PULL = "'" + ScmItemEvents.PULL_REQUEST.value() + "'";
    private static final String ISSUE = "'" + ScmItemEvents.ISSUE.value() + "'";
    private static final String STATE = "(CASE WHEN w.native_state IS NOT NULL THEN lower(w.native_state)"
            + " WHEN w.state='MERGED' OR coalesce(w.is_merged,false) THEN 'merged' ELSE lower(w.state) END)";
    private static final String PLACE = "(lower(provider.type)||'.repository.'||r.id)";
    private static final String LAST = "coalesce(w.updated_at,w.created_at)";
    private static final String OPEN = "w.state='OPEN' AND NOT coalesce(w.is_draft,false)";
    private static final String MERGED = "(w.state='MERGED' OR coalesce(w.is_merged,false))";
    private static final String SUBMITTED = "('APPROVED','CHANGES_REQUESTED','COMMENTED')";
    // GitHub removes a request when the reviewer answers. GitLab keeps the reviewer with a state.
    private static final String ASKED = "(q.review_state IS NULL OR q.review_state IN ('UNREVIEWED','REVIEW_STARTED'))";
    /** What the reader may read of each repository, one row for each kind; {@code files} is 1 if its files too. */
    private static final String READABLE = "unnest(CAST(:connections AS bigint[]),CAST(:repositories AS bigint[]),"
            + "CAST(:kinds AS text[]),CAST(:files AS bigint[])) AS readable(connection_id,repository_id,kind,files)";
    // The checks belong to the code: a reader without the files does not learn their result.
    private static final String CHECKS = "(CASE WHEN readable.files=1 THEN w.head_check_state END)";
    /** The one thing that an open pull or merge request waits for: the first that holds. */
    private static final String LANE = "(CASE WHEN coalesce(w.is_draft,false) THEN 'draft'"
            + " WHEN w.review_decision='CHANGES_REQUESTED' THEN 'changes' WHEN " + CHECKS + "='FAILURE' THEN 'failed'"
            + " WHEN EXISTS (SELECT 1 FROM pull_request_requested_reviewers q WHERE q.pull_request_id=w.id AND "
            + ASKED + ") THEN 'review' WHEN w.review_decision='APPROVED' THEN 'merge' ELSE 'none' END)";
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

    private static final Map<Feature, String> KINDS =
            Map.of(Feature.ISSUES, ScmItemEvents.ISSUE.value(), Feature.CHANGES, ScmItemEvents.PULL_REQUEST.value());
    private static final Map<String, String> GROUP =
            Map.of("tool", "provider.type", "kind", "i.kind", "state", STATE, "place", PLACE, "lane", LANE);

    private final RepositoryReadAccess access;
    private final ScmItemReferences references;
    private final ScmPlaces accounts;
    private final PersonKeys keys;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    /**
     * A question with its keys resolved for one reader.
     *
     * @param places the keys of the asked place and the places inside it; null if no place was asked
     * @param persons the stored accounts of the asked person; null if no person was asked
     * @param from the start of the period, included; null if the question has no period
     * @param to the end of the period, excluded
     */
    record Filter(
            WorkItemQuery query,
            @Nullable Set<String> places,
            @Nullable Set<Long> persons,
            @Nullable Set<Long> waitsFor,
            @Nullable Instant from,
            @Nullable Instant to,
            Instant now) {}

    record Position(Instant at, long id) {}

    record Listed(List<WorkItemRowDTO> content, @Nullable Position next) {}

    /**
     * @param before the same group in the period before; null if it was not counted
     * @param oldest the earliest opening in the group
     * @param latest the latest recorded change in the group
     */
    record Group(
            Map<String, String> by,
            int count,
            @Nullable Integer before,
            @Nullable Instant oldest,
            @Nullable Instant latest) {}

    /** @param total null if the reader may read no repository with the asked kind of work: that is not zero */
    record Counted(@Nullable Integer total, @Nullable Integer before, List<Group> groups) {}

    record Measured(
            Map<String, String> by,
            int count,
            @Nullable Long lower,
            @Nullable Long median,
            @Nullable Long upper) {}

    /** @param oldestFirst by opening, oldest first; otherwise by the latest recorded change, newest first */
    public Listed page(
            long workspaceId, long accountId, Filter filter, boolean oldestFirst, @Nullable Position after, int size) {
        var statement = new Statement(workspaceId, access.features(workspaceId, accountId), filter);
        var sql = new StringBuilder("SELECT i.id,i.kind,i.source_id,i.parent_id,i.connection_id,i.source_tool,")
                .append(PLACE)
                .append(",")
                .append(STATE)
                .append("""
                    ,w.issue_type='PULL_REQUEST',w.is_draft,w.comments_count,
                    CASE WHEN readable.files=1 THEN w.head_ref_name END,CASE WHEN readable.files=1 THEN w.base_ref_name END,
                    w.created_at,w.closed_at,w.merged_at,""")
                .append(LAST)
                .append("""
                    ,w.author_id,w.id,
                    (SELECT ms.title FROM milestone ms WHERE ms.id=w.milestone_id AND ms.provider_id=w.provider_id
                        AND NOT ms.authored_text_erased),
                    (SELECT min(q.requested_at) FROM pull_request_requested_reviewers q
                        WHERE q.pull_request_id=w.id AND\s""")
                .append(ASKED)
                .append(") ")
                .append(statement.text(""));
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
        var content = items(workspaceId, accountId, rows);
        Position next = null;
        if (more) {
            var last = rows.getLast();
            next = new Position(Objects.requireNonNull(instant(last[oldestFirst ? 13 : 16])), number(last[0]));
        }
        return new Listed(content, next);
    }

    /**
     * @param previous the same question for the period before; null if the question has no such period
     * @param by keys of {@link #GROUP}, {@code day}, {@code stage} or {@code person}; the service checked them
     */
    public Counted counts(long workspaceId, long accountId, Filter filter, @Nullable Filter previous, List<String> by) {
        var grants = access.features(workspaceId, accountId);
        var statement = new Statement(workspaceId, grants, filter);
        if (!statement.offered(session())) return new Counted(null, null, List.of());
        int total = statement.count(session());
        Integer before = previous == null ? null : new Statement(workspaceId, grants, previous).count(session());
        if (by.isEmpty()) return new Counted(total, before, List.of());
        if (by.contains("stage")) {
            var groups = new ArrayList<Group>();
            for (var stage : List.of("opened", "review", "merged")) {
                var staged = new Filter(
                        filter.query().with("stage", stage),
                        filter.places(),
                        filter.persons(),
                        filter.waitsFor(),
                        filter.from(),
                        filter.to(),
                        filter.now());
                var row = new Statement(workspaceId, grants, staged).span(session());
                Integer earlier = previous == null
                        ? null
                        : new Statement(
                                        workspaceId,
                                        grants,
                                        new Filter(
                                                previous.query().with("stage", stage),
                                                previous.places(),
                                                previous.persons(),
                                                previous.waitsFor(),
                                                previous.from(),
                                                previous.to(),
                                                previous.now()))
                                .count(session());
                groups.add(new Group(
                        Map.of("stage", stage), number(row[0]).intValue(), earlier, instant(row[1]), instant(row[2])));
            }
            return new Counted(total, before, groups);
        }
        String role = Objects.requireNonNullElse(filter.query().get("role"), "author");
        var select = new StringBuilder("SELECT ");
        var join = "";
        for (var key : by) {
            String expression = switch (key) {
                case "day" -> "to_char(" + statement.moment() + " AT TIME ZONE 'UTC','YYYY-MM-DD')";
                // A week begins on Monday.
                case "week" -> "to_char(date_trunc('week'," + statement.moment() + " AT TIME ZONE 'UTC'),'YYYY-MM-DD')";
                case "person" -> "CAST(acting.user_id AS text)";
                default -> Objects.requireNonNull(GROUP.get(key));
            };
            select.append(expression).append(",");
            if (key.equals("person")) join = acting(role, filter.from() != null);
        }
        select.append("count(*),min(w.created_at),max(").append(LAST).append(") ");
        var sql = select + statement.text(join) + " GROUP BY "
                + String.join(
                        ",",
                        IntStream.rangeClosed(1, by.size())
                                .mapToObj(Integer::toString)
                                .toList())
                + " ORDER BY " + (by.size() + 1) + " DESC,1 LIMIT " + GROUPS;
        var rows = statement.query(session(), sql).getResultList();
        int person = by.indexOf("person");
        Map<Long, String> personKeys = Map.of();
        if (person >= 0) {
            var users = new HashSet<Long>();
            for (var row : rows) if (row[person] != null) users.add(Long.valueOf((String) row[person]));
            personKeys = keysOf(workspaceId, people(workspaceId, users));
        }
        // Two accounts of one member make one group.
        var groups = new LinkedHashMap<Map<String, String>, Group>();
        for (var row : rows) {
            var value = new TreeMap<String, String>();
            boolean named = true;
            for (int index = 0; index < by.size(); index++) {
                String cell = (String) row[index];
                if (index == person) {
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
                    instant(row[by.size() + 1]),
                    instant(row[by.size() + 2]));
            groups.merge(value, group, WorkItemListRepository::sum);
        }
        return new Counted(total, before, List.copyOf(groups.values()));
    }

    /** @param by keys of {@link #GROUP}; the question holds the measure */
    public List<Measured> durations(long workspaceId, long accountId, Filter filter, List<String> by) {
        var statement = new Statement(workspaceId, access.features(workspaceId, accountId), filter);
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
                        + " WHERE q.pull_request_id=w.id UNION SELECT v.author_id FROM pull_request_review v"
                        + " WHERE v.pull_request_id=w.id AND v.provider_id=w.provider_id AND v.state IN " + SUBMITTED
                        + " AND v.author_id IS NOT NULL) acting ON true";
            default -> " JOIN LATERAL (SELECT w.author_id AS user_id WHERE w.author_id IS NOT NULL) acting ON true";
        };
    }

    private static Group sum(Group left, Group right) {
        return new Group(
                left.by(),
                left.count() + right.count(),
                null,
                earlier(left.oldest(), right.oldest()),
                later(left.latest(), right.latest()));
    }

    private static @Nullable Instant earlier(@Nullable Instant left, @Nullable Instant right) {
        return left == null ? right : right == null || left.isBefore(right) ? left : right;
    }

    private static @Nullable Instant later(@Nullable Instant left, @Nullable Instant right) {
        return left == null ? right : right == null || left.isAfter(right) ? left : right;
    }

    private List<WorkItemRowDTO> items(long workspaceId, long accountId, List<Object[]> rows) {
        if (rows.isEmpty()) return List.of();
        var refs = new ArrayList<ItemRef>();
        var ids = new ArrayList<Long>();
        var users = new HashSet<Long>();
        for (var row : rows) {
            ids.add(number(row[0]));
            refs.add(new ItemRef(
                    workspaceId,
                    number(row[0]),
                    new ItemKind((String) row[1]),
                    number(row[2]),
                    number(row[3]),
                    number(row[4]),
                    (String) row[5]));
            if (row[17] != null) users.add(number(row[17]));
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
        record Standing(long user, String role) {}
        var standing = new HashMap<Long, List<Standing>>();
        for (var row : session()
                .createNativeQuery("""
                    SELECT i.id,x.role,x.user_id FROM item i JOIN issue w ON w.id=i.source_id
                    JOIN LATERAL (
                        SELECT 'assignee' AS role,a.user_id FROM issue_assignee a WHERE a.issue_id=w.id
                        UNION ALL SELECT 'reviewer',q.user_id FROM pull_request_requested_reviewers q
                        WHERE q.pull_request_id=w.id) x ON true
                    WHERE i.workspace_id=:workspaceId AND i.id=ANY(CAST(:items AS bigint[])) ORDER BY x.role,x.user_id
                    """, Object[].class)
                .setParameter("workspaceId", workspaceId)
                .setParameter("items", items, Long[].class)
                .getResultList()) {
            standing.computeIfAbsent(number(row[0]), ignored -> new ArrayList<>())
                    .add(new Standing(number(row[2]), (String) row[1]));
            users.add(number(row[2]));
        }
        var people = people(workspaceId, users);
        var personKeys = keysOf(workspaceId, people);
        var previews = references.preview(workspaceId, accountId, refs);
        var result = new ArrayList<WorkItemRowDTO>();
        for (var row : rows) {
            long id = number(row[0]);
            var preview = previews.get(id);
            // The statement asks what the reference asks, so this holds unless a row changed its shape between them.
            if (preview == null || !(preview.reference() instanceof ProviderReference.Visible reference))
                throw new IllegalStateException("A listed work item has no reference");
            var named = new ArrayList<WorkPersonDTO>();
            if (row[17] != null) person(number(row[17]), "author", people, personKeys, named);
            for (var entry : standing.getOrDefault(id, List.of()))
                person(entry.user(), entry.role(), people, personKeys, named);
            boolean change = Boolean.TRUE.equals(row[8]);
            result.add(new WorkItemRowDTO(
                    Long.toString(id),
                    (String) row[1],
                    (String) row[5],
                    reference.withItemId(Long.toString(id)),
                    (String) row[6],
                    (String) row[7],
                    change ? Boolean.TRUE.equals(row[9]) : null,
                    labels.getOrDefault(id, List.of()),
                    row[10] == null ? null : number(row[10]).intValue(),
                    change ? (String) row[11] : null,
                    change ? (String) row[12] : null,
                    (String) row[19],
                    named,
                    Objects.requireNonNull(instant(row[13])),
                    instant(row[14]),
                    instant(row[15]),
                    instant(row[16]),
                    null,
                    instant(row[20])));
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

    private Map<Long, Person> people(long workspaceId, Set<Long> users) {
        return users.isEmpty() ? Map.of() : accounts.accounts(workspaceId, users);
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

        Statement(long workspaceId, Map<Source, Set<Feature>> grants, Filter filter) {
            query = filter.query();
            period = filter.from() != null;
            values.put("workspaceId", workspaceId);
            var connections = new ArrayList<Long>();
            var repositories = new ArrayList<Long>();
            var kinds = new ArrayList<String>();
            var files = new ArrayList<Long>();
            grants.forEach((source, features) -> KINDS.forEach((feature, kind) -> {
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
            if (query.has("tool")) {
                text.append(" AND provider.type=:tool");
                values.put("tool", Objects.requireNonNull(query.get("tool")));
            }
            if (query.has("kind")) {
                text.append(" AND i.kind=:kind");
                values.put("kind", Objects.requireNonNull(query.get("kind")));
            } else if (query.changesOnly()) text.append(" AND i.kind=").append(PULL);
            if (query.has("state")) {
                text.append(" AND ").append(STATE).append("=:state");
                values.put("state", Objects.requireNonNull(query.get("state")));
            }
            if (query.has("url")) {
                text.append(" AND w.html_url=:url");
                values.put("url", Objects.requireNonNull(query.get("url")));
            }
            if (filter.places() != null) {
                text.append(" AND ").append(PLACE).append("=ANY(CAST(:places AS text[]))");
                words.put("places", filter.places().toArray(String[]::new));
            }
            if (filter.persons() != null) {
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
                                    case "reviewer" -> reviewer;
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
                numbers.put("persons", filter.persons().toArray(Long[]::new));
            }
            switch (query.get("stage")) {
                case "opened" -> {
                    if (period) text.append(" AND w.created_at>=:from AND w.created_at<:to");
                }
                case "review" -> {
                    if (period)
                        text.append(
                                        " AND (EXISTS (SELECT 1 FROM pull_request_requested_reviewers q"
                                                + " WHERE q.pull_request_id=w.id AND q.requested_at>=:from AND q.requested_at<:to)"
                                                + " OR EXISTS (SELECT 1 FROM pull_request_review v WHERE v.pull_request_id=w.id"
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
            switch (query.get("waits")) {
                case "review" -> {
                    text.append(" AND ")
                            .append(OPEN)
                            .append(" AND EXISTS (SELECT 1 FROM pull_request_requested_reviewers q"
                                    + " WHERE q.pull_request_id=w.id AND ")
                            .append(ASKED);
                    if (filter.waitsFor() != null) {
                        text.append(" AND q.user_id=ANY(CAST(:waitsFor AS bigint[]))");
                        numbers.put("waitsFor", filter.waitsFor().toArray(Long[]::new));
                    }
                    // A request without a stored time is never older than anything.
                    if (query.has("olderThan")) {
                        text.append(" AND q.requested_at<:asked");
                        values.put("asked", filter.now().minus(query.olderThan()));
                    }
                    text.append(")");
                }
                case "author" ->
                    text.append(" AND ")
                            .append(OPEN)
                            .append(" AND (w.review_decision='CHANGES_REQUESTED' OR " + CHECKS + "='FAILURE')");
                case "checks" -> text.append(" AND ").append(OPEN).append(" AND " + CHECKS + "='PENDING'");
                case null, default -> {}
            }
            if (query.has("lane")) {
                text.append(" AND w.state='OPEN'");
                if (!"open".equals(query.get("lane"))) {
                    text.append(" AND ").append(LANE).append("=:lane");
                    values.put("lane", Objects.requireNonNull(query.get("lane")));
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

        /** Whether the reader may read a repository that can hold the asked work, also if it holds none now. */
        boolean offered(Session session) {
            var sql = "SELECT count(*) FROM " + READABLE + " JOIN repository r ON r.id=readable.repository_id"
                    + " JOIN identity_provider_view provider ON provider.id=r.provider_id"
                    + " WHERE (CAST(:tool AS text) IS NULL OR provider.type=:tool)"
                    + " AND (CAST(:kind AS text) IS NULL OR readable.kind=:kind)"
                    + " AND (CAST(:places AS text[]) IS NULL OR " + PLACE + "=ANY(CAST(:places AS text[])))"
                    + " AND EXISTS (SELECT 1 FROM " + ScmItemQueryRepository.ACTIVE_MONITORS
                    + " monitor WHERE monitor.workspace_id=:workspaceId"
                    + " AND monitor.connection_id=readable.connection_id AND monitor.provider_id=r.provider_id"
                    + " AND monitor.native_id=r.native_id AND monitor.name_with_owner=r.name_with_owner)";
            String kind = query.get("kind") == null && query.changesOnly()
                    ? ScmItemEvents.PULL_REQUEST.value()
                    : query.get("kind");
            var asked = session.createNativeQuery(sql, Long.class)
                    .setParameter("workspaceId", values.get("workspaceId"))
                    .setParameter("tool", query.get("tool"), String.class)
                    .setParameter("kind", kind, String.class)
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
