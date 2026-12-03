package de.tum.cit.aet.hephaestus.core.privacy;

import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredMessageDeletions;
import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredRecordDeletions;
import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredTeamProjects;
import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredTeamWork;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@Profile("erasure-recovery")
@ConditionalOnServerRole
final class RestoredOwnerContent {
    private static final int PAGE_SIZE = 256;

    private final JdbcTemplate jdbc;
    private final RestoredMessageDeletions messages;
    private final RestoredRecordDeletions records;
    private final RestoredTeamWork teamWork;
    private final RestoredTeamProjects teams;

    RestoredOwnerContent(
            JdbcTemplate jdbc,
            RestoredMessageDeletions messages,
            RestoredRecordDeletions records,
            RestoredTeamWork teamWork,
            RestoredTeamProjects teams) {
        this.jdbc = jdbc;
        this.messages = messages;
        this.records = records;
        this.teamWork = teamWork;
        this.teams = teams;
    }

    void removeTeamsAgain(
            List<PersonDataRecovery.TeamRemoval> removed, List<PersonDataRecovery.TeamMemberRemoval> members) {
        for (var team : removed) teams.removeAgain(team.workspaceId(), team.teamId());
        for (var member : members) teams.removeMemberAgain(member.workspaceId(), member.teamId(), member.accountId());
        // Every start, whatever the manifest lists: no record tells which links staff revoked after the restore point.
        teams.forgetJoinLinks();
    }

    void replayTeamWork(
            List<PersonDataRecovery.TeamVersionWithdrawal> versions,
            List<PersonDataRecovery.WorkspaceDeparture> departures) {
        for (var version : versions) teamWork.withdrawAgain(version.workspaceId(), version.versionId());
        for (var departure : departures) {
            teamWork.deleteDepartedNotesAgain(departure.workspaceId(), departure.accountId());
            teams.removeDepartedAgain(departure.workspaceId(), departure.accountId());
        }
    }

    /**
     * Sets or clears each course end again, in the order the journal recorded them. A workspace that the restore does
     * not hold, or that is purged, keeps none.
     */
    void changeCourseEndsAgain(List<PersonDataRecovery.CourseEndChange> changes) {
        for (var change : changes) {
            boolean standing = Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT EXISTS (SELECT 1 FROM workspace WHERE id = ? AND status <> 'PURGED')",
                    Boolean.class,
                    change.workspaceId()));
            if (standing)
                teamWork.changeCourseEndAgain(change.workspaceId(), change.courseEndsOn(), change.keepUntil());
        }
    }

    void deleteAgain(List<PersonDataRecovery.MessageDeletion> deletedMessages, Set<UUID> recordIds) {
        for (var message : deletedMessages) messages.deleteAgain(message.workspaceId(), message.entryId());
        if (recordIds.isEmpty()) return;

        // The manifest has goal IDs only. The owning adapter checks them under each account's row policy.
        long afterId = 0L;
        while (true) {
            var page = jdbc.query(
                    "SELECT id FROM account WHERE id > ? ORDER BY id LIMIT ?",
                    (rs, row) -> rs.getLong(1),
                    afterId,
                    PAGE_SIZE);
            if (page.isEmpty()) return;
            for (long accountId : page) records.deleteAgain(accountId, recordIds);
            afterId = page.getLast();
        }
    }
}
