package de.tum.cit.aet.hephaestus.project.adapter;

import de.tum.cit.aet.hephaestus.core.privacy.spi.LiveJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * A person's project teams and the team decisions that they recorded (ADR 0165). An erasure deletes the memberships,
 * and the database removes the person's host grants and pairing requests with them. The person's submitted versions
 * have ended by then, so no withdrawal is left. A decision is the team's record: it keeps its note and loses its
 * author.
 *
 * <p>Both stores are live: a row written between the preview and the request goes too. The memberships go after the
 * person's submitted versions, which the membership delete would otherwise end team by team, and before the workspace
 * memberships, whose delete would take them first.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores({"project_team_member", "team_decision"})
public class ProjectTeamPersonDataCatalog implements PersonDataCatalog {

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(
                new LiveJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "project_team_member",
                        "project_team_member",
                        "t.account_id=:account",
                        "id,workspace_id,team_id,joined_at",
                        "id,workspace_id",
                        "",
                        -134),
                new LiveJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "team_decision",
                        "team_decision",
                        "t.decided_by=:account",
                        "id,workspace_id,team_id,version_id,practice_id,problem_identity,state,note,decided_at",
                        "id,workspace_id",
                        "decided_by=NULL",
                        -132));
    }
}
