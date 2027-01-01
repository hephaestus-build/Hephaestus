package de.tum.cit.aet.hephaestus.context.entities.items.scm;

import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnection;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemQueryRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PersonSourceScope;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryMonitors;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourcePeople;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ToolWorkPeople.Part;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ToolWorkPeople.Place;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ToolWorkPeople.StoredReview;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ToolWorkPeople.StoredWork;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkPeople;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Who has a role on a piece of SCM work. {@link SourcePeople} answers with
 * every role, for person scope selection and source suppression. {@link #subjectsForSource} and {@link #changeSubjects}
 * answer for read admission: whose refusal keeps the work, or its change, from AI (ADR 0178 § Update — 2026-12-22).
 */
@Component
@RequiredArgsConstructor
public class ScmPersonSourceIdentityContributor implements SourcePeople.Indexed {
    private final JdbcTemplate jdbc;
    private final ScmItemQueryRepository selections;
    private final RecordedConnections connections;
    private final WorkPeople work;
    private final RepositoryMonitors monitors;

    /** Whose work the change of a pull request is: its author, and who wrote or committed its commits. */
    private static final Set<Part> CHANGE = Set.of(Part.AUTHOR, Part.COMMIT_AUTHOR, Part.COMMITTER);

    @Override
    public Map<ItemRef, Long> selectedSources(long workspaceId, List<ItemRef> items) {
        Map<ItemRef, Long> found = new LinkedHashMap<>();
        var ids = items.stream().map(ItemRef::itemId).distinct().toList();
        if (ids.isEmpty()) return Map.of();
        for (var row : selections.nodes(workspaceId, ids)) {
            var item =
                    new ItemRef(row.getWorkspaceId(), row.getId(), new ItemKind(row.getKind()), row.getConnectionId());
            found.put(item, row.getRowId());
        }
        return found;
    }

    @Override
    public PersonSourceScope scope() {
        return PersonSourceScope.SCM_SOURCES;
    }

    @Override
    public Set<String> itemKinds() {
        return ScmItemEvents.ALL.stream().map(ItemKind::value).collect(Collectors.toUnmodifiableSet());
    }

    @Override
    public List<Long> sourceIds(PersonScope person) {
        return work.itemsNaming(person.userIds());
    }

    @Override
    public List<PersonIdentity> identitiesForSource(long workspaceId, String itemKind, long sourceId) {
        // Tree captures omit Git authorship; person attribution stays with the source work.
        if (new ItemKind(itemKind).isRepository()) return List.of();
        if (!itemKinds().contains(itemKind)) throw new IllegalArgumentException("Unsupported SCM item kind");
        if (itemKind.equals(ScmItemEvents.PULL_REQUEST_REVIEW.value())) {
            var review = work.reviews(List.of(sourceId)).get(sourceId);
            if (review == null) return List.of();
            var parents = jdbc.query("""
                    SELECT p.id FROM item child
                    JOIN item_connection c ON c.workspace_id=child.workspace_id AND c.item_id=child.id
                    JOIN item parent ON parent.workspace_id=c.workspace_id AND parent.id=c.parent_item_id
                    JOIN public.scm_item_row v ON v.kind=child.kind AND v.server_id=child.server_id
                        AND v.native_id=child.native_number
                    JOIN public.scm_review_parent p ON p.server_id=parent.server_id
                        AND p.native_id=parent.native_number AND p.id=v.parent_row_id
                    WHERE child.workspace_id=? AND child.kind='github.pull_request_review' AND v.id=?
                        AND parent.kind='github.pull_request' AND p.id=?
                    """, (rs, row) -> rs.getLong(1), workspaceId, sourceId, review.changeId());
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
        if (new ItemKind(itemKind).isIssue() || new ItemKind(itemKind).isChange())
            return rolesForSources(Set.of(Part.AUTHOR), workspaceId, itemKind, sourceIds);
        // A repository or a file attributes no one; see identitiesForSource.
        Map<Long, List<PersonIdentity>> subjects = new LinkedHashMap<>();
        sourceIds.forEach(id -> subjects.put(id, List.of()));
        if (!itemKind.equals(ScmItemEvents.PULL_REQUEST_REVIEW.value()) || subjects.isEmpty()) return subjects;
        work.reviews(sourceIds).forEach((id, review) -> {
            if (review.author() != null) subjects.put(id, List.of(review.author()));
        });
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
                CHANGE,
                workspaceId,
                new ItemKind(itemKind).isChange() ? itemKind : ScmItemEvents.PULL_REQUEST.value(),
                Set.copyOf(pulls.values()));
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
        var erased = work.changesWithErasedCommitAuthor(Set.copyOf(pulls.values()));
        return pulls.entrySet().stream()
                .filter(entry -> erased.contains(entry.getValue()))
                .map(Map.Entry::getKey)
                .collect(Collectors.toUnmodifiableSet());
    }

    /** The sources whose change has a commit that the person wrote, by item kind ({@link WorkPeople#changesWrittenBy}). */
    public Map<String, Set<Long>> sourcesWithChangeBy(PersonScope person) {
        var pulls = work.changesWrittenBy(person.userIds());
        if (pulls.isEmpty()) return Map.of();
        // The rows of all tools share one sequence, so an ID belongs to a change of one kind only.
        return Map.of(
                ScmItemEvents.PULL_REQUEST.value(),
                pulls,
                ScmItemEvents.MERGE_REQUEST.value(),
                pulls,
                ScmItemEvents.PULL_REQUEST_REVIEW.value(),
                work.reviewsOf(pulls));
    }

    /** The pull request whose change each source holds: itself, or that of a submitted review. No other kind has one. */
    private Map<Long, Long> pullsOf(String itemKind, Collection<Long> sourceIds) {
        Map<Long, Long> pulls = new HashMap<>();
        if (new ItemKind(itemKind).isChange()) sourceIds.forEach(id -> pulls.put(id, id));
        else if (itemKind.equals(ScmItemEvents.PULL_REQUEST_REVIEW.value()))
            work.reviews(sourceIds).forEach((id, review) -> pulls.put(id, review.changeId()));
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
        if (!new ItemKind(itemKind).isIssue() && !new ItemKind(itemKind).isChange())
            return SourcePeople.Indexed.super.identitiesForSources(workspaceId, itemKind, sourceIds);
        return rolesForSources(EnumSet.allOf(Part.class), workspaceId, itemKind, sourceIds);
    }

    private Map<Long, List<PersonIdentity>> rolesForSources(
            Set<Part> parts, long workspaceId, String itemKind, Collection<Long> sourceIds) {
        Map<Long, List<PersonIdentity>> identities = new LinkedHashMap<>();
        sourceIds.forEach(id -> identities.put(id, new ArrayList<>()));
        if (identities.isEmpty()) return identities;
        var ofKind = work.stored(identities.keySet()).values().stream()
                .filter(item -> item.repository() != null && item.change() == isChange(itemKind))
                .toList();
        var counted = new HashSet<>(connected(workspaceId, ofKind));
        var others = ofKind.stream()
                .map(StoredWork::id)
                .filter(id -> !counted.contains(id))
                .toList();
        counted.addAll(indexed(workspaceId, itemKind, others));
        work.roles(counted, parts)
                .forEach(role ->
                        Objects.requireNonNull(identities.get(role.itemId())).add(role.person()));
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
        if (itemKind.equals(ScmItemEvents.PULL_REQUEST_REVIEW.value()))
            return indexed(
                    workspaceId,
                    itemKind,
                    work.reviews(sourceIds).values().stream()
                            .filter(StoredReview::authorErased)
                            .map(StoredReview::id)
                            .toList());
        if (!new ItemKind(itemKind).isIssue() && !new ItemKind(itemKind).isChange()) return Set.of();
        var erased = work.stored(sourceIds).values().stream()
                .filter(item -> item.authorErased() && item.change() == isChange(itemKind))
                .toList();
        var ofWorkspace = new HashSet<>(indexed(
                workspaceId, itemKind, erased.stream().map(StoredWork::id).toList()));
        var others =
                erased.stream().filter(item -> !ofWorkspace.contains(item.id())).toList();
        ofWorkspace.addAll(connected(workspaceId, others));
        return Set.copyOf(ofWorkspace);
    }

    private static boolean isChange(String itemKind) {
        return new ItemKind(itemKind).isChange();
    }

    /** Those of the sources that the workspace holds an item of. */
    private Set<Long> indexed(long workspaceId, String itemKind, Collection<Long> sourceIds) {
        if (sourceIds.isEmpty()) return Set.of();
        return selections.held(workspaceId, itemKind, sourceIds.toArray(Long[]::new));
    }

    /** The issues and pull requests among {@code items} whose repository is connected to the workspace. */
    private Set<Long> connected(long workspaceId, Collection<StoredWork> items) {
        if (items.isEmpty()) return Set.of();
        // A disconnected connection still says which server the workspace read from. The address decides, not the
        // provider's ID: another spelling of the address has an ID of its own.
        List<RecordedConnection> servers = connections.findAll(workspaceId);
        Map<Place, Boolean> connectedRepository = new HashMap<>();
        return items.stream()
                .filter(item -> item.repository() != null
                        && connectedRepository.computeIfAbsent(
                                item.repository(),
                                place -> servers.stream()
                                        .anyMatch(server -> isAt(place, server)
                                                && monitors.find(workspaceId, server.connectionId(), place.nativeId())
                                                        .isPresent())))
                .map(StoredWork::id)
                .collect(Collectors.toUnmodifiableSet());
    }

    private static boolean isAt(Place place, RecordedConnection connection) {
        return connection.kind().name().equals(place.tool()) && connection.isAt(place.serverUrl());
    }
}
