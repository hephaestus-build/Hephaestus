package de.tum.cit.aet.hephaestus.mentor.practices.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.practices.review.TeamReviewRows;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * A person's own export holds the feedback of a team review that was addressed to them, while they are a member, after
 * they left and while team mentoring is off: a right of access does not end with a team (ADR 0167 decision 3, the
 * reader ceiling of #5597). What a team review addressed to another member is not theirs to export.
 */
class TeamReviewExportIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private FeedbackExportRepository exports;

    @Autowired
    private JdbcClient jdbc;

    @Test
    void shouldExportWhatATeamReviewAddressedToThePersonOnly() {
        databaseTestUtils.cleanDatabase();
        Scenario scm = data.scenario();
        long ws = scm.workspace().getId();
        long person = Objects.requireNonNull(scm.account().getId());
        var rows = new TeamReviewRows(jdbc);
        rows.teamMentoring(ws, true);
        UUID team = rows.team(ws, person);
        var other = data.member(ws);
        jdbc.sql("INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (:id, :ws, :team, :account, now())")
                .param("id", UUID.randomUUID())
                .param("ws", ws)
                .param("team", team)
                .param("account", Objects.requireNonNull(other.getId()))
                .update();
        var at = Instant.now().minusSeconds(3600);
        var theirs = data.result(scm, ResultOutcome.NOT_MET, at);
        var anothers = data.result(
                new Scenario(
                        scm.workspace(),
                        other,
                        scm.practice(),
                        data.onOtherWork(scm).item()),
                ResultOutcome.NOT_MET,
                at);
        rows.readBy(theirs.getReviewId(), team);
        rows.readBy(anothers.getReviewId(), team);
        var toThePerson = rows.feedback(theirs.getReviewId(), theirs, "ON_WORK", "DELIVERED", null, true);
        var toAnother = rows.feedback(anothers.getReviewId(), anothers, "ON_WORK", "DELIVERED", null, true);

        assertThat(received(person))
                .as("a current member")
                .contains(toThePerson)
                .doesNotContain(toAnother);
        // The export is the person's right of access, whatever the team mentoring setting: off, nobody reads the team's
        // reviews, and the person still exports what was addressed to them.
        rows.teamMentoring(ws, false);
        assertThat(received(person))
                .as("while team mentoring is off")
                .contains(toThePerson)
                .doesNotContain(toAnother);

        jdbc.sql("DELETE FROM project_team_member WHERE team_id = :team AND account_id = :account")
                .param("team", team)
                .param("account", person)
                .update();

        assertThat(received(person)).as("a former member").contains(toThePerson).doesNotContain(toAnother);
    }

    private List<UUID> received(long account) {
        return exports
                .findReceived(
                        account,
                        FeedbackState.VISIBLE_TO_DEVELOPER.stream()
                                .map(Enum::name)
                                .toList())
                .stream()
                .map(FeedbackExportRepository.Received::getFeedbackId)
                .toList();
    }
}
