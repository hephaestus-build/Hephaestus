package de.tum.cit.aet.hephaestus.agentruns.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SourceItems.Match;
import de.tum.cit.aet.hephaestus.agentruns.contract.PersonalConversations;
import de.tum.cit.aet.hephaestus.agentruns.contract.ReportDrafts;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.spi.ReviewJobCancellation;
import de.tum.cit.aet.hephaestus.agentruns.spi.ReviewJobSettlement;
import de.tum.cit.aet.hephaestus.reviews.adapter.ReviewPersonalSources;
import de.tum.cit.aet.hephaestus.reviews.scan.ScanReportTestData;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import tools.jackson.databind.ObjectMapper;

class AgentJobSourceIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ScanReportTestData data;

    @Autowired
    NamedParameterJdbcTemplate jdbc;

    @Autowired
    ObjectMapper mapper;

    @Autowired
    PersonalConversations mentor;

    @Autowired
    ReportDrafts instance;

    @Test
    void shouldMatchTheScanMemberOnlyAsADirectSourceInTheSameWorkspace() {
        var scenario = data.scenario();
        var scan = data.scan(scenario, ReviewStatus.COMPLETE, Instant.now());
        var file = data.result(scenario, scan).getItemId();
        var workspace = scan.getWorkspaceId();
        var job = jdbc.getJdbcTemplate()
                .queryForObject(
                        "SELECT id FROM review_job WHERE workspace_id=? AND review_id=?",
                        UUID.class,
                        workspace,
                        scan.getId());
        assertThat(jobs(new Match(workspace, file, true)).rows())
                .extracting(row -> row.columns().get("id"))
                .containsExactly(String.valueOf(job));
        assertThat(jobs(new Match(workspace, file, false)).rows()).isEmpty();
        assertThat(jobs(new Match(workspace + 1, file, true)).rows()).isEmpty();
        assertThat(jobs(new Match(workspace + 1, scan.getItemId(), true)).rows())
                .isEmpty();
    }

    private PersonDataSelection jobs(Match match) {
        var catalog = new AgentPersonDataCatalog(
                jdbc,
                mapper,
                List.of(),
                mock(ReviewJobCancellation.class),
                mock(ReviewJobSettlement.class),
                mock(AgentRuns.class),
                new ReviewPersonalSources(jdbc, (issues, threads, documents) -> List.of(match)),
                mentor,
                instance);
        return catalog.contributors().stream()
                .filter(store -> store.store().equals("review_job"))
                .findFirst()
                .orElseThrow()
                .select(new PersonScope(null, List.of(), List.of(), List.of(), List.of(), List.of(1L)));
    }
}
