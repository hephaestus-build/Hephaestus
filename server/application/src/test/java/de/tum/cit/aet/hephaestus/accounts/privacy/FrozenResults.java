package de.tum.cit.aet.hephaestus.accounts.privacy;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

/** An active person erasure that froze results and has not deleted them yet (#5223). */
public final class FrozenResults {

    /** Without null values, as the mapper of the server writes the request. */
    private static final JsonMapper JSON = JsonMapper.builder()
            .changeDefaultPropertyInclusion(inclusion -> inclusion.withValueInclusion(JsonInclude.Include.NON_NULL))
            .build();

    private FrozenResults() {}

    /**
     * Stores the request and returns its id. Its scope names nobody, but it has one, as every active request has: each
     * export of an answer reads the scope of every active request, also that of a test beside this one.
     *
     * @param state ERASING or FAILED
     */
    public static UUID freeze(JdbcTemplate jdbc, String state, long workspace, UUID... results) {
        UUID request = UUID.randomUUID();
        var rows = Arrays.stream(results)
                .map(result -> new PersonDataSelection.RowKey(
                        Map.of("id", result.toString(), "workspace_id", Long.toString(workspace))))
                .toList();
        jdbc.update(
                "INSERT INTO person_data_request(id, state, created_at, expires_at, version, scope_json,"
                        + " selections_json, counts_json, completed_json)"
                        + " VALUES (?, ?, now(), now() + interval '1 day', 0, ?, ?, '{}', '{}')",
                request,
                state,
                JSON.writeValueAsString(new PersonScope(null, List.of(), List.of())),
                JSON.writeValueAsString(Map.of("result", new PersonDataSelection(rows))));
        return request;
    }
}
