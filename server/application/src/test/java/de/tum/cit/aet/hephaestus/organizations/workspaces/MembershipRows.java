package de.tum.cit.aet.hephaestus.organizations.workspaces;

import static org.assertj.core.api.Assertions.assertThat;

import org.springframework.jdbc.core.JdbcTemplate;

/** Changes a membership beside a request, as another person does, with the locks of {@link MembershipService}. */
public final class MembershipRows {
    private MembershipRows() {}

    /** Makes the admin a member. The caller's transaction then holds the workspace row, as each role change does. */
    public static void demote(JdbcTemplate jdbc, long workspaceId, long accountId) {
        jdbc.queryForObject("SELECT id FROM workspace WHERE id = ? FOR NO KEY UPDATE", Long.class, workspaceId);
        assertThat(jdbc.update(
                        "UPDATE membership SET role = 'MEMBER' WHERE workspace_id = ? AND account_id = ? AND role = 'ADMIN'",
                        workspaceId,
                        accountId))
                .isEqualTo(1);
    }
}
