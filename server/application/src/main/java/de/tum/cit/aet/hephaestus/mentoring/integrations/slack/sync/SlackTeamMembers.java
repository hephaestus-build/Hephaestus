package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.sync;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageGrant;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageRequests;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.events.SlackParticipantConsentGate;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunWriteCheck;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
@Transactional
class SlackTeamMembers {
    private final MessageRequests connections;
    private final OwnerScope owners;
    private final JdbcTemplate jdbc;
    private final SlackMemberLists.LinkedPeople people;
    private final SlackParticipantConsentGate consent;
    private final SyncRunWriteCheck writes;

    public void invalidate(MessageGrant grant) {
        check(grant);
        owners.ofWorkspaceJob(grant.workspaceId());
        jdbc.update("""
            UPDATE slack.channel SET team_members_complete=false, members_complete=false, is_public=false
            WHERE workspace_id=? AND connection_id=? AND slack_team_id=?
            """, grant.workspaceId(), grant.connectionId(), grant.teamId());
    }

    public void replace(MessageGrant grant, Map<String, Boolean> users) {
        check(grant);
        people.hold(grant.teamId(), users.keySet());
        var admitted = users.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .filter(row -> consent.admitMember(grant.workspaceId(), grant.teamId(), row.getKey()))
                .toList();
        owners.ofWorkspaceJob(grant.workspaceId());
        jdbc.update("""
            DELETE FROM slack.team_member WHERE workspace_id=? AND connection_id=? AND slack_team_id=?
            """, grant.workspaceId(), grant.connectionId(), grant.teamId());
        if (!admitted.isEmpty())
            jdbc.batchUpdate(
                    """
            INSERT INTO slack.team_member(workspace_id,connection_id,slack_team_id,slack_user_id,guest)
            VALUES (?,?,?,?,?)
            """,
                    admitted.stream()
                            .map(member -> new Object[] {
                                grant.workspaceId(),
                                grant.connectionId(),
                                grant.teamId(),
                                member.getKey(),
                                member.getValue()
                            })
                            .toList());
        jdbc.update("""
            UPDATE slack.channel SET team_members_complete=true
            WHERE workspace_id=? AND connection_id=? AND slack_team_id=?
            """, grant.workspaceId(), grant.connectionId(), grant.teamId());
    }

    private void check(MessageGrant grant) {
        writes.checkWithConnection();
        if (connections.find(grant.workspaceId()).filter(grant::equals).isEmpty()) throw new SlackSyncWrites.Changed();
    }
}
