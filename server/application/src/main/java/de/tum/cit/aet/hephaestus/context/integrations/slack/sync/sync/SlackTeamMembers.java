package de.tum.cit.aet.hephaestus.context.integrations.slack.sync.sync;

import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageGrant;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageRequests;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackParticipantConsentGate;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackSyncWrites;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunWriteCheck;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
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
    private final JdbcClient jdbc;
    private final SlackMemberLists.LinkedPeople people;
    private final SlackParticipantConsentGate consent;
    private final SyncRunWriteCheck writes;

    public void invalidate(MessageGrant grant) {
        check(grant);
        owners.ofWorkspaceJob(grant.workspaceId());
        jdbc.sql("""
            UPDATE slack.channel SET team_members_complete=false, members_complete=false, is_public=false
            WHERE workspace_id=? AND connection_id=? AND slack_team_id=?
            """)
                .params(grant.workspaceId(), grant.connectionId(), grant.teamId())
                .update();
    }

    public void replace(MessageGrant grant, Map<String, Boolean> users) {
        check(grant);
        people.hold(grant.teamId(), users.keySet());
        var admitted = users.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .filter(row -> consent.admitMember(grant.workspaceId(), grant.teamId(), row.getKey()))
                .toList();
        owners.ofWorkspaceJob(grant.workspaceId());
        jdbc.sql("""
            DELETE FROM slack.team_member WHERE workspace_id=? AND connection_id=? AND slack_team_id=?
            """)
                .params(grant.workspaceId(), grant.connectionId(), grant.teamId())
                .update();
        if (!admitted.isEmpty())
            jdbc.sql("""
            INSERT INTO slack.team_member(workspace_id,connection_id,slack_team_id,slack_user_id,guest)
            SELECT ?,?,?,member.slack_user_id,member.guest
            FROM unnest(CAST(? AS text[]),CAST(? AS boolean[])) AS member(slack_user_id,guest)
            """)
                    .params(
                            grant.workspaceId(),
                            grant.connectionId(),
                            grant.teamId(),
                            admitted.stream().map(Map.Entry::getKey).toArray(String[]::new),
                            admitted.stream().map(Map.Entry::getValue).toArray(Boolean[]::new))
                    .update();
        jdbc.sql("""
            UPDATE slack.channel SET team_members_complete=true
            WHERE workspace_id=? AND connection_id=? AND slack_team_id=?
            """)
                .params(grant.workspaceId(), grant.connectionId(), grant.teamId())
                .update();
    }

    private void check(MessageGrant grant) {
        writes.checkWithConnection();
        if (connections.find(grant.workspaceId()).filter(grant::equals).isEmpty()) throw new SlackSyncWrites.Changed();
    }
}
