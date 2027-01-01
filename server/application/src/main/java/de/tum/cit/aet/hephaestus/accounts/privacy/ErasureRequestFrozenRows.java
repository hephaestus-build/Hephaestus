package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataStoreReceipt;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasureRequestRows;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ErasureRequestFrozenRows implements ErasureRequestRows {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    @Override
    public List<PersonIdentity> erased() {
        return jdbc.query(
                """
                SELECT server_id, provider_user_key, NULLIF(provider_team_id, '') FROM identity_restriction
                WHERE kind = 'ERASED' ORDER BY server_id, provider_user_key, provider_team_id
                """,
                (rs, row) ->
                        new PersonIdentity(rs.getLong(1), Objects.requireNonNull(rs.getString(2)), rs.getString(3)));
    }

    @Override
    public List<String> providerTypes() {
        return Arrays.stream(IdentityProviderType.values()).map(Enum::name).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<PersonIdentity> erased(String type) {
        return jdbc.query(
                """
                SELECT r.server_id, r.provider_user_key, NULLIF(r.provider_team_id, '')
                FROM identity_restriction r JOIN integration_server p ON p.id = r.server_id
                WHERE r.kind = 'ERASED' AND p.type = ?
                ORDER BY r.server_id, r.provider_user_key, r.provider_team_id
                """,
                (rs, row) ->
                        new PersonIdentity(rs.getLong(1), Objects.requireNonNull(rs.getString(2)), rs.getString(3)),
                type);
    }

    @Override
    public Held held(PersonIdentity identity) {
        Map<String, Set<PersonDataSelection.RowKey>> frozen = new HashMap<>();
        boolean everyRow = false;
        for (Request request : jdbc.query(
                """
                SELECT q.selections_json, q.completed_json, q.selected_again_at IS NULL
                FROM identity_restriction r
                JOIN person_data_request q ON q.id = r.active_request_id
                WHERE r.server_id = ? AND r.provider_user_key = ? AND r.provider_team_id = ? AND r.kind = 'ERASED'
                  AND q.state IN ('ERASING','FAILED') AND q.selections_json IS NOT NULL
                FOR SHARE OF q
                """,
                (rs, row) -> new Request(
                        Objects.requireNonNull(rs.getString(1)),
                        Objects.requireNonNullElse(rs.getString(2), "{}"),
                        rs.getBoolean(3)),
                identity.serverId(),
                identity.subject(),
                identity.providerTeamId())) {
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

    @Override
    public List<Unfinished> unfinished() {
        return jdbc.query(
                """
                SELECT scope_json, selections_json, completed_json FROM person_data_request
                WHERE state IN ('ERASING','FAILED') AND selections_json IS NOT NULL
                ORDER BY id
                """,
                (rs, row) -> new Unfinished(
                        mapper.readValue(Objects.requireNonNull(rs.getString(1)), PersonScope.class),
                        mapper.readValue(rs.getString(2), new TypeReference<Map<String, PersonDataSelection>>() {}),
                        PersonDataStoreReceipt.read(mapper, rs.getString(3)).keySet()));
    }

    private record Request(String selections, String completed, boolean selectsAgain) {}
}
