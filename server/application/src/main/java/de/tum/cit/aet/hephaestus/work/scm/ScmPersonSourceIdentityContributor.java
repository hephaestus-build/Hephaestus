package de.tum.cit.aet.hephaestus.work.scm;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnection;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.spi.PersonSourceScope;
import de.tum.cit.aet.hephaestus.work.spi.SourcePeople;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Component;

/**
 * Who has a role on a piece of SCM work. {@link SourcePeople} answers with
 * every role, for person scope selection and source suppression. {@link #subjectsForSource} and {@link #changeSubjects}
 * answer for read admission: whose refusal keeps the work, or its change, from AI (ADR 0178 § Update — 2026-12-22).
 */
@Component
@RequiredArgsConstructor
public class ScmPersonSourceIdentityContributor implements SourcePeople {
    private final JdbcTemplate jdbc;
    private final ItemIndexService index;
    private final RecordedConnections connections;
    static final String ROLES = """
        SELECT id AS source_id,author_id AS user_id FROM issue
        UNION ALL SELECT id,merged_by_id FROM issue
        UNION ALL SELECT id,closed_by_id FROM issue
        UNION ALL SELECT pull_request_id,requested_by_id FROM pull_request_requested_reviewers
        UNION ALL SELECT pull_request_id,requested_by_id FROM pull_request_requested_team
        UNION ALL SELECT issue_id,user_id FROM issue_assignee
        UNION ALL SELECT pull_request_id,user_id FROM pull_request_requested_reviewers
        UNION ALL SELECT issue_id,author_id FROM issue_comment
        UNION ALL SELECT pull_request_id,author_id FROM pull_request_review
        UNION ALL SELECT pull_request_id,resolved_by_id FROM pull_request_review_thread
        UNION ALL SELECT pull_request_id,author_id FROM pull_request_review_comment
        UNION ALL SELECT cp.pull_request_id,c.author_id FROM commit_pull_request cp JOIN git_commit c ON c.id=cp.commit_id
        UNION ALL SELECT cp.pull_request_id,c.committer_id FROM commit_pull_request cp JOIN git_commit c ON c.id=cp.commit_id
        UNION ALL SELECT cp.pull_request_id,c.user_id FROM commit_pull_request cp JOIN commit_contributor c ON c.commit_id=cp.commit_id
        """;

    /** The role whose work the whole item is: its author. */
    private static final String AUTHOR_ROLE = "SELECT id AS source_id,author_id AS user_id FROM issue\n";

    /** The people whose work a pull request's change is: its author, and who wrote its commits. */
    private static final String CHANGE_ROLES = """
        SELECT id AS source_id,author_id AS user_id FROM issue
        UNION ALL SELECT cp.pull_request_id,c.author_id FROM commit_pull_request cp JOIN git_commit c ON c.id=cp.commit_id
        UNION ALL SELECT cp.pull_request_id,c.committer_id FROM commit_pull_request cp JOIN git_commit c ON c.id=cp.commit_id
        UNION ALL SELECT cp.pull_request_id,c.user_id FROM commit_pull_request cp JOIN commit_contributor c ON c.commit_id=cp.commit_id
        """;

    @Override
    public PersonSourceScope scope() {
        return PersonSourceScope.SCM_SOURCES;
    }

    @Override
    public Set<String> itemKinds() {
        return Set.of(
                ScmItemEvents.ISSUE.value(),
                ScmItemEvents.PULL_REQUEST.value(),
                ScmItemEvents.PULL_REQUEST_REVIEW.value(),
                ScmItemEvents.REPOSITORY.value(),
                ScmItemEvents.FILE.value());
    }

    @Override
    public List<Long> sourceIds(PersonScope person) {
        return jdbc.query(
                "SELECT DISTINCT source_id FROM (" + ROLES + ") roles WHERE user_id=ANY(?) ORDER BY source_id",
                (rs, row) -> rs.getLong(1),
                new SqlArrayValue("bigint", person.userIds().toArray()));
    }

    @Override
    public List<PersonIdentity> identitiesForSource(long workspaceId, String itemKind, long sourceId) {
        // Tree captures omit Git authorship; person attribution stays with the source work.
        if (itemKind.equals(ScmItemEvents.REPOSITORY.value()) || itemKind.equals(ScmItemEvents.FILE.value()))
            return List.of();
        if (!itemKinds().contains(itemKind)) throw new IllegalArgumentException("Unsupported SCM item kind");
        if (itemKind.equals(ScmItemEvents.PULL_REQUEST_REVIEW.value())) {
            var parents = jdbc.query(
                    "SELECT parent.source_id FROM item child JOIN item parent ON parent.workspace_id=child.workspace_id AND parent.id=child.parent_id JOIN pull_request_review review ON review.id=child.source_id AND review.pull_request_id=parent.source_id WHERE child.workspace_id=? AND child.kind=? AND child.source_id=? AND parent.kind=?",
                    (rs, row) -> rs.getLong("source_id"),
                    workspaceId,
                    ScmItemEvents.PULL_REQUEST_REVIEW.value(),
                    sourceId,
                    ScmItemEvents.PULL_REQUEST.value());
            return parents.isEmpty()
                    ? List.of()
                    : identitiesForSource(workspaceId, ScmItemEvents.PULL_REQUEST.value(), parents.getFirst());
        }
        return Objects.requireNonNull(
                identitiesForSources(workspaceId, itemKind, List.of(sourceId)).get(sourceId));
    }

    /**
     * The people whose own work the whole item is. Their refusal keeps it from AI reads; anyone else on it has only
     * their own words left out. A submitted review is its reviewer's work; its pull request's title, description and
     * comments are the words of others. Whether the item is of the workspace is the caller's check.
     */
    public List<PersonIdentity> subjectsForSource(long workspaceId, String itemKind, long sourceId) {
        return Objects.requireNonNull(
                subjectsForSources(workspaceId, itemKind, List.of(sourceId)).get(sourceId));
    }

    /** {@link #subjectsForSource} of each of {@code sourceIds}, keyed by source id; every id has an entry. */
    public Map<Long, List<PersonIdentity>> subjectsForSources(
            long workspaceId, String itemKind, Collection<Long> sourceIds) {
        if (itemKind.equals(ScmItemEvents.ISSUE.value()) || itemKind.equals(ScmItemEvents.PULL_REQUEST.value()))
            return rolesForSources(AUTHOR_ROLE, workspaceId, itemKind, sourceIds);
        // A repository or a file attributes no one; see identitiesForSource.
        Map<Long, List<PersonIdentity>> subjects = new LinkedHashMap<>();
        sourceIds.forEach(id -> subjects.put(id, List.of()));
        if (!itemKind.equals(ScmItemEvents.PULL_REQUEST_REVIEW.value()) || subjects.isEmpty()) return subjects;
        jdbc.query(
                """
                SELECT review.id,u.provider_id,u.native_id::text FROM pull_request_review review
                JOIN "user" u ON u.id=review.author_id
                WHERE review.id=ANY(?)
                """,
                rs -> {
                    subjects.put(
                            rs.getLong(1),
                            List.of(new PersonIdentity(rs.getLong(2), Objects.requireNonNull(rs.getString(3)), null)));
                },
                new SqlArrayValue("bigint", subjects.keySet().toArray()));
        return subjects;
    }

    /**
     * The people whose work the change of each of {@code sourceIds} is, keyed by source id: for a pull request, or a
     * submitted review of one, the pull request's author and the authors, committers and co-authors of its commits.
     * Their refusal keeps the diff, the tree and the commit records from AI reads, and nothing else. An id without a
     * change has no entry; no other item kind has one.
     */
    public Map<Long, List<PersonIdentity>> changeSubjects(
            long workspaceId, String itemKind, Collection<Long> sourceIds) {
        var pulls = pullsOf(itemKind, sourceIds);
        var people = rolesForSources(
                CHANGE_ROLES, workspaceId, ScmItemEvents.PULL_REQUEST.value(), Set.copyOf(pulls.values()));
        Map<Long, List<PersonIdentity>> subjects = new HashMap<>();
        pulls.forEach((id, pull) -> subjects.put(id, Objects.requireNonNull(people.get(pull))));
        return subjects;
    }

    /**
     * Those of {@code sourceIds} whose change has a commit that an erasure took the author's text off. The mark of an erased
     * committer does not count: Git names somebody else as the author.
     */
    public Set<Long> sourcesOfErasedChangeAuthors(String itemKind, Collection<Long> sourceIds) {
        var pulls = pullsOf(itemKind, sourceIds);
        if (pulls.isEmpty()) return Set.of();
        var erased = Set.copyOf(jdbc.query(
                """
                SELECT DISTINCT cp.pull_request_id FROM commit_pull_request cp JOIN git_commit c ON c.id=cp.commit_id
                WHERE cp.pull_request_id=ANY(?) AND c.authored_text_erased
                """,
                (rs, row) -> rs.getLong(1),
                new SqlArrayValue("bigint", Set.copyOf(pulls.values()).toArray())));
        return pulls.entrySet().stream()
                .filter(entry -> erased.contains(entry.getValue()))
                .map(Map.Entry::getKey)
                .collect(Collectors.toUnmodifiableSet());
    }

    /**
     * The sources whose change has a commit that the person wrote, by item kind: as its author or a co-author, or as its
     * committer when nobody is linked as the author and both roles have the same email. The erasure takes that author off
     * the commit too, so this condition follows the trigger function {@code git_commit_keeps_erased}.
     */
    public Map<String, Set<Long>> sourcesWithChangeBy(PersonScope person) {
        if (person.userIds().isEmpty()) return Map.of();
        var users = new SqlArrayValue("bigint", person.userIds().toArray());
        var pulls = Set.copyOf(jdbc.query("""
                SELECT DISTINCT cp.pull_request_id FROM commit_pull_request cp WHERE cp.commit_id IN (
                    SELECT id FROM git_commit WHERE author_id=ANY(?)
                    UNION ALL SELECT id FROM git_commit WHERE committer_id=ANY(?) AND author_id IS NULL
                        AND author_email<>'' AND lower(author_email)=lower(committer_email)
                    UNION ALL SELECT commit_id FROM commit_contributor
                    WHERE user_id=ANY(?) AND role IN ('AUTHOR','CO_AUTHOR'))
                """, (rs, row) -> rs.getLong(1), users, users, users));
        if (pulls.isEmpty()) return Map.of();
        var reviews = Set.copyOf(jdbc.query(
                "SELECT id FROM pull_request_review WHERE pull_request_id=ANY(?)",
                (rs, row) -> rs.getLong(1),
                new SqlArrayValue("bigint", pulls.toArray())));
        return Map.of(ScmItemEvents.PULL_REQUEST.value(), pulls, ScmItemEvents.PULL_REQUEST_REVIEW.value(), reviews);
    }

    /** The pull request whose change each source holds: itself, or that of a submitted review. No other kind has one. */
    private Map<Long, Long> pullsOf(String itemKind, Collection<Long> sourceIds) {
        Map<Long, Long> pulls = new HashMap<>();
        if (itemKind.equals(ScmItemEvents.PULL_REQUEST.value())) sourceIds.forEach(id -> pulls.put(id, id));
        else if (itemKind.equals(ScmItemEvents.PULL_REQUEST_REVIEW.value()) && !sourceIds.isEmpty())
            jdbc.query(
                    "SELECT id,pull_request_id FROM pull_request_review WHERE id=ANY(?)",
                    rs -> {
                        pulls.put(rs.getLong(1), rs.getLong(2));
                    },
                    new SqlArrayValue("bigint", sourceIds.toArray()));
        return pulls;
    }

    /**
     * {@link #identitiesForSource} of many issues or pull requests: their repositories and each repository's workspace
     * connection are read once, and the people of every source in one query. A source's people count only while its
     * repository is connected to the workspace or the workspace holds an item of it. A review's attribution is its pull
     * request's, read one review at a time as above.
     */
    @Override
    public Map<Long, List<PersonIdentity>> identitiesForSources(
            long workspaceId, String itemKind, Collection<Long> sourceIds) {
        if (!itemKinds().contains(itemKind)) throw new IllegalArgumentException("Unsupported SCM item kind");
        if (!itemKind.equals(ScmItemEvents.ISSUE.value()) && !itemKind.equals(ScmItemEvents.PULL_REQUEST.value()))
            return SourcePeople.super.identitiesForSources(workspaceId, itemKind, sourceIds);
        return rolesForSources(ROLES, workspaceId, itemKind, sourceIds);
    }

    private Map<Long, List<PersonIdentity>> rolesForSources(
            String roles, long workspaceId, String itemKind, Collection<Long> sourceIds) {
        Map<Long, List<PersonIdentity>> identities = new LinkedHashMap<>();
        sourceIds.forEach(id -> identities.put(id, new ArrayList<>()));
        if (identities.isEmpty()) return identities;
        var ids = new SqlArrayValue("bigint", identities.keySet().toArray());
        var connected = connected(workspaceId, ids);
        // Constrain the union key directly. The joined issue filter alone does not reach every commit role branch.
        jdbc.query(
                "SELECT DISTINCT i.id,u.provider_id,u.native_id::text FROM (" + roles + """
                    ) roles JOIN issue i ON i.id=roles.source_id
                    JOIN "user" u ON u.id=roles.user_id
                    WHERE roles.source_id=ANY(?) AND i.repository_id IS NOT NULL AND (
                        i.id=ANY(?)
                        OR EXISTS (SELECT 1 FROM item a WHERE a.workspace_id=?
                            AND a.kind=? AND a.source_id=i.id)) AND i.issue_type=?
                    """,
                rs -> {
                    Objects.requireNonNull(identities.get(rs.getLong(1)))
                            .add(new PersonIdentity(rs.getLong(2), Objects.requireNonNull(rs.getString(3)), null));
                },
                ids,
                new SqlArrayValue("bigint", connected.toArray()),
                workspaceId,
                itemKind,
                issueType(itemKind));
        identities.replaceAll((id, people) -> List.copyOf(people));
        return identities;
    }

    /** SCM work names people only by their provider identity. */
    @Override
    public Map<Long, Set<Long>> accountsForSources(long workspaceId, String itemKind, Collection<Long> sourceIds) {
        return Map.of();
    }

    /**
     * The issues and pull requests whose author an erasure took off them (#6208). A submitted review is an erased
     * person's work when they wrote the review or its pull request.
     */
    @Override
    public Set<Long> sourcesOfErasedAuthors(long workspaceId, String itemKind, Collection<Long> sourceIds) {
        if (sourceIds.isEmpty()) return Set.of();
        var ids = new SqlArrayValue("bigint", sourceIds.toArray());
        boolean submittedReview = itemKind.equals(ScmItemEvents.PULL_REQUEST_REVIEW.value());
        List<Long> erased;
        if (submittedReview) erased = jdbc.query("""
                    SELECT review.id FROM pull_request_review review JOIN issue pull ON pull.id=review.pull_request_id
                    WHERE review.id=ANY(?) AND (review.authored_text_erased OR pull.authored_text_erased)
                    """, (rs, row) -> rs.getLong(1), ids);
        else if (itemKind.equals(ScmItemEvents.ISSUE.value()) || itemKind.equals(ScmItemEvents.PULL_REQUEST.value()))
            erased = jdbc.query(
                    "SELECT id FROM issue WHERE id=ANY(?) AND issue_type=? AND authored_text_erased",
                    (rs, row) -> rs.getLong(1),
                    ids,
                    issueType(itemKind));
        else return Set.of();
        Set<Long> ofWorkspace = index
                .idsOfSources(
                        workspaceId,
                        erased.stream()
                                .map(id -> new ItemIndexService.Source(itemKind, id))
                                .toList())
                .values()
                .stream()
                .map(ItemIndexService.Source::sourceId)
                .collect(Collectors.toCollection(HashSet::new));
        if (!submittedReview && !ofWorkspace.containsAll(erased))
            ofWorkspace.addAll(connected(workspaceId, new SqlArrayValue("bigint", erased.toArray())));
        return Set.copyOf(ofWorkspace);
    }

    private static String issueType(String itemKind) {
        return itemKind.equals(ScmItemEvents.PULL_REQUEST.value()) ? "PULL_REQUEST" : "ISSUE";
    }

    /** The issues and pull requests among {@code ids} whose repository is connected to the workspace. */
    private Set<Long> connected(long workspaceId, SqlArrayValue ids) {
        Map<Long, RepositorySource> repositoryOf = new HashMap<>();
        jdbc.query(
                """
                SELECT i.id,r.native_id,p.type,p.server_url FROM issue i
                JOIN repository r ON r.id=i.repository_id JOIN identity_provider_view p ON p.id=r.provider_id
                WHERE i.id=ANY(?)
                """,
                rs -> {
                    repositoryOf.put(
                            rs.getLong(1),
                            new RepositorySource(
                                    rs.getLong(2),
                                    Objects.requireNonNull(rs.getString(3)),
                                    ScmOrigin.of(rs.getString(4))));
                },
                ids);
        // A disconnected connection still says which server the workspace read from.
        List<RecordedConnection> servers = connections.findAll(workspaceId);
        Map<RepositorySource, Boolean> connectedRepository = new HashMap<>();
        return repositoryOf.entrySet().stream()
                .filter(entry -> connectedRepository.computeIfAbsent(
                        entry.getValue(),
                        source -> servers.stream().anyMatch(source::isAt) && monitors(workspaceId, source)))
                .map(Map.Entry::getKey)
                .collect(Collectors.toSet());
    }

    private boolean monitors(long workspaceId, RepositorySource source) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM repository_to_monitor rm WHERE rm.workspace_id=? AND rm.native_id=?)",
                Boolean.class,
                workspaceId,
                source.nativeRepositoryId()));
    }

    private record RepositorySource(long nativeRepositoryId, String type, Optional<String> origin) {
        boolean isAt(RecordedConnection connection) {
            return connection.kind().name().equals(type)
                    && origin.filter(connection::isAt).isPresent();
        }
    }
}
