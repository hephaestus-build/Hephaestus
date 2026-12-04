package de.tum.cit.aet.hephaestus.core.privacy;

import de.tum.cit.aet.hephaestus.core.privacy.spi.ErasureRequestRows;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ErasureRequestFrozenRows implements ErasureRequestRows {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    @Override
    public List<PersonIdentity> erasedWithoutTeam() {
        return jdbc.query(
                """
                SELECT DISTINCT provider_id, provider_user_key FROM identity_restriction
                WHERE kind = 'ERASED' AND team_key = '' ORDER BY provider_id, provider_user_key
                """,
                (rs, row) -> new PersonIdentity(rs.getLong(1), Objects.requireNonNull(rs.getString(2)), null));
    }

    @Override
    public Map<String, Set<PersonDataSelection.RowKey>> frozenRows(PersonIdentity identity) {
        Map<String, Set<PersonDataSelection.RowKey>> frozen = new HashMap<>();
        for (String selections : jdbc.queryForList(
                """
                SELECT q.selections_json FROM identity_restriction r
                JOIN person_data_request q ON q.id = r.active_request_id
                WHERE r.provider_id = ? AND r.provider_user_key = ? AND r.team_key = ? AND r.kind = 'ERASED'
                  AND q.state IN ('ERASING','FAILED') AND q.selections_json IS NOT NULL
                """,
                String.class,
                identity.providerId(),
                identity.subject(),
                identity.teamKey())) {
            Map<String, PersonDataSelection> stores =
                    mapper.readValue(Objects.requireNonNull(selections), new TypeReference<>() {});
            stores.forEach((store, selection) -> frozen.computeIfAbsent(store, ignored -> new HashSet<>())
                    .addAll(selection.rows()));
        }
        return frozen;
    }
}
