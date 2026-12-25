package de.tum.cit.aet.hephaestus.work.scm;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.work.spi.RecordedScmWork;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class StoredScmWork implements RecordedScmWork {
    private final JdbcTemplate jdbc;

    @Override
    public Map<Long, Set<Long>> peopleOn(Collection<Long> itemIds) {
        Map<Long, Set<Long>> people = new HashMap<>();
        if (itemIds.isEmpty()) return people;
        jdbc.query(
                "SELECT DISTINCT source_id, user_id FROM (" + ScmPersonSourceIdentityContributor.ROLES
                        + ") roles WHERE source_id = ANY(?) AND user_id IS NOT NULL",
                rs -> {
                    people.computeIfAbsent(rs.getLong(1), item -> new TreeSet<>())
                            .add(rs.getLong(2));
                },
                bigints(itemIds));
        return people;
    }

    @Override
    public Set<Long> missingRepositories(Collection<Long> repositoryIds) {
        return ids("""
                SELECT asked.id FROM unnest(?) AS asked(id)
                WHERE NOT EXISTS (SELECT 1 FROM repository stored WHERE stored.id = asked.id)
                """, bigints(repositoryIds));
    }

    @Override
    public Set<Long> repositoriesOf(PersonScope person) {
        var users = bigints(person.userIds());
        return ids("""
                SELECT repository_id FROM git_commit WHERE author_id = ANY(?) OR committer_id = ANY(?)
                UNION SELECT c.repository_id FROM commit_contributor p JOIN git_commit c ON c.id = p.commit_id
                    WHERE p.user_id = ANY(?)
                UNION SELECT repository_id FROM issue WHERE id = ANY(?) AND repository_id IS NOT NULL
                """, users, users, users, bigints(person.scmArtifactIds()));
    }

    private Set<Long> ids(String sql, Object... arguments) {
        return new TreeSet<>(jdbc.query(sql, (rs, row) -> rs.getLong(1), arguments));
    }

    private static SqlArrayValue bigints(Collection<Long> ids) {
        return new SqlArrayValue("bigint", ids.toArray());
    }
}
