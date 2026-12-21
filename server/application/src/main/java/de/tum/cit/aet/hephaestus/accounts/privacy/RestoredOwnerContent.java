package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredConversationDeletions;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredMessageDeletions;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredPersonalQuestionDeletions;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredRecordDeletions;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredTeamProjects;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredTeamWork;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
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
    private final RestoredConversationDeletions conversations;
    private final RestoredPersonalQuestionDeletions questions;
    private final RestoredRecordDeletions records;
    private final RestoredTeamWork teamWork;
    private final RestoredTeamProjects teams;

    RestoredOwnerContent(
            JdbcTemplate jdbc,
            RestoredMessageDeletions messages,
            RestoredConversationDeletions conversations,
            RestoredPersonalQuestionDeletions questions,
            RestoredRecordDeletions records,
            RestoredTeamWork teamWork,
            RestoredTeamProjects teams) {
        this.jdbc = jdbc;
        this.messages = messages;
        this.conversations = conversations;
        this.questions = questions;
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
     * Sets or clears each workspace's and each team project's end again, in the order the journal recorded them. A
     * project's end changes that project alone; a workspace's end caps every project of the workspace.
     */
    void changeDefaultProjectEndsAgain(List<PersonDataRecovery.WorkEndChange> changes) {
        for (var change : changes) {
            @Nullable UUID teamId = change.teamId();
            if (teamId == null) {
                teamWork.changeDefaultProjectEndAgain(change.workspaceId(), change.endsOn(), change.keepUntil());
            } else {
                teamWork.changeTeamProjectEndAgain(change.workspaceId(), teamId, change.endsOn(), change.keepUntil());
            }
        }
    }

    void deleteAgain(
            List<PersonDataRecovery.MessageDeletion> deletedMessages,
            List<PersonDataRecovery.ConversationDeletion> deletedConversations,
            List<PersonDataRecovery.PersonalQuestionsDeletion> deletedQuestions,
            Set<UUID> recordIds) {
        // A deletion also takes derived answers. It must see the question before an edit redacts it.
        for (var message : deletedMessages)
            if (message.beforeRevision() == null) messages.deleteAgain(message.workspaceId(), message.entryId());
        for (var deletion : deletedConversations)
            conversations.deleteAgain(
                    deletion.workspaceId(), deletion.accountId(), deletion.through(), deletion.entryIds());
        for (var message : deletedMessages) {
            @Nullable Long beforeRevision = message.beforeRevision();
            if (beforeRevision != null)
                messages.eraseBeforeRevision(message.workspaceId(), message.entryId(), beforeRevision);
        }
        for (var deletion : deletedQuestions) questions.deleteAgain(deletion.accountId(), deletion.requestIds());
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
