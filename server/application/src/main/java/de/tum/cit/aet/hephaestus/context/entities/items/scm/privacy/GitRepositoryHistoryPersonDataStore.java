package de.tum.cit.aet.hephaestus.context.entities.items.scm.privacy;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** Raw Git history is an upstream cache, not a person-editable application record. */
public final class GitRepositoryHistoryPersonDataStore extends JdbcPersonDataStore {
    private final StoredWorkReader stored;

    public GitRepositoryHistoryPersonDataStore(
            NamedParameterJdbcTemplate jdbc, ObjectMapper mapper, StoredWorkReader stored) {
        super(jdbc, mapper, "git.repository_history", "git.repository", """
                t.id IN (SELECT repository_id FROM git.commit
                    WHERE author_id=ANY(:users) OR committer_id=ANY(:users)
                    OR id IN (SELECT commit_id FROM commit_contributor WHERE user_id=ANY(:users)))
                """, "id,server_id,native_id", "id", "");
        this.stored = stored;
    }

    /** With the path and the page of each repository that its tool still stores. */
    @Override
    public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
        List<JsonNode> rows = super.export(selection, frozenScope);
        var repositories = stored
                .repositories(rows.stream().map(row -> row.path("id").asLong()).toList())
                .stream()
                .collect(Collectors.toMap(StoredRepository::id, Function.identity()));
        for (JsonNode row : rows) {
            var repository = repositories.get(row.path("id").asLong());
            if (repository != null && row instanceof ObjectNode entry)
                entry.put("name_with_owner", repository.path()).put("html_url", repository.url());
        }
        return rows;
    }

    /**
     * The person job cancels affected attempts and erases their folders; upstream history stays
     * intact.
     */
    @Override
    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
        return 0;
    }
}
