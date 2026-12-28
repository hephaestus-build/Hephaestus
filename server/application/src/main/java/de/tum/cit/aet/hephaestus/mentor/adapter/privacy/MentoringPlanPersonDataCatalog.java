package de.tum.cit.aet.hephaestus.mentor.adapter.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.LiveJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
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
 * Where a Mentoring Plan names the person: as one of its people, as its contact or as the admin who published it. The
 * versions of a plan name nobody, so they stay. A request spans workspaces and keeps its account binding, so it reaches
 * these rows only through the functions that compare the bound account.
 *
 * <p>Also what the person changed about the milestones of a plan. Those rows answer to the bound account itself, also in
 * a workspace that the person left.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores({"mentoring_plan_person", "mentoring_plan_person_milestone", "mentoring_plan_seen"})
@ErasesColumns("mentoring_plan_person.account_id")
public class MentoringPlanPersonDataCatalog implements PersonDataCatalog.MentorStores {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(
                new Names(jdbc, mapper),
                // Live: the person can change a milestone until the erasure stops the writers.
                new LiveJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "mentoring_plan_person_milestone",
                        "mentoring_plan_person_milestone",
                        "t.account_id=:account",
                        "plan_id,milestone,workspace_id,days_later,left_out,done_at",
                        "account_id,plan_id,milestone,workspace_id",
                        "",
                        388),
                new LiveJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "mentoring_plan_seen",
                        "mentoring_plan_seen",
                        "t.account_id=:account",
                        "plan_id,version,workspace_id",
                        "account_id,plan_id,version,workspace_id",
                        "",
                        389));
    }

    private record Names(NamedParameterJdbcTemplate jdbc, ObjectMapper mapper) implements PersonDataCatalog.Store {
        @Override
        public String store() {
            return "mentoring_plan_person";
        }

        @Override
        public int getOrder() {
            return 387;
        }

        /** Live: an admin can name the person until the erasure stops the writers. */
        @Override
        public boolean selectionMustStayUnchanged() {
            return false;
        }

        @Override
        public PersonDataSelection select(PersonScope person) {
            return new PersonDataSelection(jdbc.query(
                    "SELECT p.plan_id, p.role, p.workspace_id FROM public.person_mentoring_plans() p"
                            + " ORDER BY p.plan_id, p.role",
                    Map.of(),
                    (rs, row) -> new PersonDataSelection.RowKey(Map.of(
                            "plan_id", Objects.requireNonNull(rs.getString(1)),
                            "role", Objects.requireNonNull(rs.getString(2)),
                            "workspace_id", Long.toString(rs.getLong(3))))));
        }

        /** Every row says one thing about the person, so a row that came after the selection is exported too. */
        @Override
        public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
            return jdbc.query(
                    "SELECT to_jsonb(p)::text FROM public.person_mentoring_plans() p ORDER BY p.plan_id, p.role",
                    Map.of(),
                    (rs, row) -> mapper.readTree(Objects.requireNonNull(rs.getString(1))));
        }

        @Override
        public long erase(PersonDataSelection selection, PersonScope frozenScope) {
            return Objects.requireNonNull(
                    jdbc.queryForObject("SELECT public.erase_person_mentoring_plans()", Map.of(), Long.class));
        }
    }
}
