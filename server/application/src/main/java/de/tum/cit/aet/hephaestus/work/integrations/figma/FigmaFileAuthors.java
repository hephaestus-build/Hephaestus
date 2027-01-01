package de.tum.cit.aet.hephaestus.work.integrations.figma;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.spi.PersonSourceScope;
import de.tum.cit.aet.hephaestus.work.spi.SourcePeople;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** A connected file names the writer of its current version. A plugin submission has its own sender. */
@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
class FigmaFileAuthors implements SourcePeople {
    private final JdbcClient jdbc;

    @Override
    public Set<String> itemKinds() {
        return Set.of(FigmaSync.KIND);
    }

    @Override
    public PersonSourceScope scope() {
        return PersonSourceScope.INTEGRATION_ROWS;
    }

    /** {@link FigmaData} selects the author's rows directly by verified identity. */
    @Override
    public List<Long> sourceIds(PersonScope person) {
        return List.of();
    }

    @Override
    public Map<Long, Set<Long>> accountsForSources(long workspaceId, String itemKind, Collection<Long> sourceIds) {
        return Map.of();
    }

    @Override
    @Transactional(readOnly = true)
    public List<PersonIdentity> identitiesForSource(long workspaceId, String itemKind, long sourceId) {
        return Objects.requireNonNull(
                authors(workspaceId, itemKind, List.of(sourceId)).get(sourceId));
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, List<PersonIdentity>> identitiesForSources(
            long workspaceId, String itemKind, Collection<Long> sourceIds) {
        return authors(workspaceId, itemKind, sourceIds);
    }

    private Map<Long, List<PersonIdentity>> authors(
            long workspaceId, String itemKind, Collection<Long> sourceIds) {
        if (!FigmaSync.KIND.equals(itemKind)) throw new IllegalArgumentException("Expected a Figma file");
        Map<Long, List<PersonIdentity>> people = new HashMap<>();
        for (long id : sourceIds) people.put(id, new ArrayList<>());
        jdbc.sql("""
                SELECT DISTINCT f.item_id,i.server_id,f.version_author_subject
                FROM figma.file f JOIN item i ON i.workspace_id=f.workspace_id AND i.id=f.item_id
                WHERE f.workspace_id=? AND i.kind='figma.file' AND f.item_id=ANY(CAST(? AS bigint[]))
                  AND f.version_author_subject IS NOT NULL
                """)
                .params(workspaceId, sourceIds.toArray(Long[]::new))
                .query((row, index) -> Map.entry(
                        row.getLong(1),
                        new PersonIdentity(row.getLong(2), Objects.requireNonNull(row.getString(3)), null)))
                .list()
                .forEach(entry ->
                        Objects.requireNonNull(people.get(entry.getKey())).add(entry.getValue()));
        return people;
    }

    @Override
    @Transactional(readOnly = true)
    public Set<Long> sourcesOfErasedAuthors(long workspaceId, String itemKind, Collection<Long> sourceIds) {
        if (!FigmaSync.KIND.equals(itemKind)) throw new IllegalArgumentException("Expected a Figma file");
        return Set.copyOf(jdbc.sql("""
                SELECT DISTINCT item_id FROM figma.file
                WHERE workspace_id=? AND item_id=ANY(CAST(? AS bigint[])) AND version_author_subject IS NULL
                """)
                .params(workspaceId, sourceIds.toArray(Long[]::new))
                .query(Long.class)
                .list());
    }
}
