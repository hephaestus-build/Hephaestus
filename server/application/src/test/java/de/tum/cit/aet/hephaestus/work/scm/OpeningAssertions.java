package de.tum.cit.aet.hephaestus.work.scm;

import static org.assertj.core.api.Assertions.assertThat;

import org.springframework.jdbc.core.JdbcTemplate;

public record OpeningAssertions(JdbcTemplate jdbc, long workspace, long repository) {
    public void assertOpenings(boolean pull, int count) {
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM item_event WHERE workspace_id = ? AND name = ?",
                        Long.class,
                        workspace,
                        pull ? "scm.pull_request.opened" : "scm.issue.opened"))
                .isEqualTo((long) count);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM activity_event WHERE workspace_id = ? AND repository_id = ? AND event_type = ?",
                        Long.class,
                        workspace,
                        repository,
                        pull ? "PULL_REQUEST_OPENED" : "ISSUE_CREATED"))
                .isEqualTo((long) count);
    }

    public void assertReviewable(String name) {
        assertThat(jdbc.queryForObject("""
                SELECT stop_reason IS NULL AND (item_version IS NOT NULL OR pending_fence IS NOT NULL)
                FROM item_event WHERE workspace_id = ? AND name = ?
                """, Boolean.class, workspace, name)).isTrue();
    }

    public void assertLate() {
        assertThat(jdbc.queryForObject(
                        "SELECT stop_reason FROM item_event WHERE workspace_id = ? AND name = 'scm.pull_request.opened'",
                        String.class,
                        workspace))
                .isEqualTo("ARRIVED_LATE");
    }
}
