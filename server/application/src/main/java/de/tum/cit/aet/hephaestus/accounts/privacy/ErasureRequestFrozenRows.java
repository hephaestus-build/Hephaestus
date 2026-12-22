package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasureRequestRows;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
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
                """, (rs, row) -> new PersonIdentity(rs.getLong(1), Objects.requireNonNull(rs.getString(2)), null));
    }

    @Override
    public Held held(PersonIdentity identity) {
        Map<String, Set<PersonDataSelection.RowKey>> frozen = new HashMap<>();
        boolean everyRow = false;
        for (Request request : jdbc.query(
                """
                SELECT q.selections_json, q.completed_json, q.state = 'ERASING' AND q.selected_again_at IS NULL
                FROM identity_restriction r
                JOIN person_data_request q ON q.id = r.active_request_id
                WHERE r.provider_id = ? AND r.provider_user_key = ? AND r.team_key = ? AND r.kind = 'ERASED'
                  AND q.state IN ('ERASING','FAILED') AND q.selections_json IS NOT NULL
                FOR SHARE OF q
                """,
                (rs, row) -> new Request(
                        Objects.requireNonNull(rs.getString(1)),
                        Objects.requireNonNullElse(rs.getString(2), "{}"),
                        rs.getBoolean(3)),
                identity.providerId(),
                identity.subject(),
                identity.teamKey())) {
            everyRow |= request.selectsAgain();
            Map<String, PersonDataSelection> stores = mapper.readValue(request.selections(), new TypeReference<>() {});
            // A store whose step recorded its receipt no longer counts its rows. A store that re-applies its redaction
            // on retry runs again, but its redaction is idempotent, so a repair of those rows changes no receipt.
            Set<String> completed =
                    PersonDataStoreReceipt.read(mapper, request.completed()).keySet();
            stores.forEach((store, selection) -> {
                if (!completed.contains(store))
                    frozen.computeIfAbsent(store, ignored -> new HashSet<>()).addAll(selection.rows());
            });
        }
        return new Held(everyRow, frozen);
    }

    private record Request(String selections, String completed, boolean selectsAgain) {}
}
