package de.tum.cit.aet.hephaestus.plans.steps;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Where a program names the person: as one of its people, as its contact, as the admin who published it or as the admin
 * who wrote its draft or a version. What an admin wrote stays without its author, and {@code ProgramText} takes out the
 * words that mention the person. A request spans workspaces and keeps its account binding, so it reaches these rows only
 * through the functions that compare the bound account.
 *
 * <p>An admin who answers a request sees how many rows each store has. So what a person keeps for themself has no store
 * here: {@link PlansDataOwner} erases it with the account.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@ErasesColumns({"plan_program_person.account_id", "plan_program.author_id", "plan_program_version.author_id"})
class PlansPersonDataCatalog implements PersonDataCatalog {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;

    @Override
    public List<PersonDataCatalog.Store> contributors() {
        return List.of(new Names(jdbc, mapper));
    }

    private record Names(NamedParameterJdbcTemplate jdbc, ObjectMapper mapper) implements PersonDataCatalog.Store {
        @Override
        public String store() {
            return "plan_program_person";
        }

        @Override
        public List<String> dependentTables() {
            return List.of("plan_program", "plan_program_version");
        }

        /** Live: an admin can name the person until the erasure stops the writers. */
        @Override
        public boolean selectionMustStayUnchanged() {
            return false;
        }

        @Override
        public PersonDataSelection select(PersonScope person) {
            return new PersonDataSelection(jdbc.query(
                    "SELECT p.program_id, p.role, p.version, p.workspace_id FROM public.person_programs() p"
                            + " ORDER BY p.program_id, p.role, p.version",
                    Map.of(),
                    (rs, row) -> new PersonDataSelection.RowKey(Map.of(
                            "program_id", Objects.requireNonNull(rs.getString(1)),
                            "role", Objects.requireNonNull(rs.getString(2)),
                            "version", Objects.toString(rs.getString(3), "draft"),
                            "workspace_id", Long.toString(rs.getLong(4))))));
        }

        /** Every row says one thing about the person, so a row that came after the selection is exported too. */
        @Override
        public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
            return jdbc.query(
                    "SELECT to_jsonb(p)::text FROM public.person_programs() p ORDER BY p.program_id, p.role, p.version",
                    Map.of(),
                    (rs, row) -> mapper.readTree(Objects.requireNonNull(rs.getString(1))));
        }

        @Override
        public long erase(PersonDataSelection selection, PersonScope frozenScope) {
            return Objects.requireNonNull(
                    jdbc.queryForObject("SELECT public.erase_person_programs()", Map.of(), Long.class));
        }
    }
}
