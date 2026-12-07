package de.tum.cit.aet.hephaestus.core.privacy;

import de.tum.cit.aet.hephaestus.core.privacy.spi.ConversationEntriesDeleted;
import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredConversationDeletions;
import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredMentorDeletions;
import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredMessageDeletions;
import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredRecordDeletions;
import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredTeamProjects;
import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredTeamWork;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import java.util.ArrayList;
import java.util.LinkedHashMap;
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
    private final RestoredRecordDeletions records;
    private final RestoredTeamWork teamWork;
    private final RestoredTeamProjects teams;
    private final RestoredConversationDeletions conversations;
    private final RestoredMentorDeletions mentorRows;

    RestoredOwnerContent(
            JdbcTemplate jdbc,
            RestoredMessageDeletions messages,
            RestoredRecordDeletions records,
            RestoredTeamWork teamWork,
            RestoredTeamProjects teams,
            RestoredConversationDeletions conversations,
            RestoredMentorDeletions mentorRows) {
        this.jdbc = jdbc;
        this.messages = messages;
        this.records = records;
        this.teamWork = teamWork;
        this.teams = teams;
        this.conversations = conversations;
        this.mentorRows = mentorRows;
    }

    /**
     * Deletes again what the listed conversation deletes removed. The legacy rows carry their workspace. The mentor
     * rows name no person, so every account is asked under its own row policy, as for the person's records.
     */
    void deleteConversationsAgain(List<ConversationEntriesDeleted> deletions) {
        var legacyByWorkspace = new LinkedHashMap<Long, List<ConversationEntriesDeleted>>();
        List<ConversationEntriesDeleted> mentorFacts = new ArrayList<>();
        for (var deletion : deletions) {
            @Nullable Long workspaceId = deletion.workspaceId();
            if (workspaceId != null) {
                legacyByWorkspace
                        .computeIfAbsent(workspaceId, key -> new ArrayList<>())
                        .add(deletion);
            }
            if (!deletion.mentorMessageIds().isEmpty()
                    || !deletion.mentorPlaceIds().isEmpty()
                    || !deletion.mentorSourceIds().isEmpty()
                    || !deletion.mentorRequestIds().isEmpty()) {
                mentorFacts.add(deletion);
            }
        }
        // A whole deletion can span several journal facts. Decide whether a tree is empty after
        // considering all of them.
        legacyByWorkspace.forEach((workspaceId, facts) -> conversations.deleteAgain(
                workspaceId,
                facts.stream()
                        .flatMap(fact -> fact.entryIds().stream())
                        .distinct()
                        .toList(),
                facts.stream()
                        .flatMap(fact -> fact.residueIds().stream())
                        .distinct()
                        .toList(),
                facts.stream()
                        .flatMap(fact -> fact.conversationIds().stream())
                        .distinct()
                        .toList()));
        if (mentorFacts.isEmpty()) return;
        long afterId = 0L;
        while (true) {
            var page = jdbc.query(
                    "SELECT id FROM account WHERE id > ? ORDER BY id LIMIT ?",
                    (rs, row) -> rs.getLong(1),
                    afterId,
                    PAGE_SIZE);
            if (page.isEmpty()) return;
            // Each validated fact has at most MAX_IDS ids. Merging them can exceed PostgreSQL's bind limit.
            for (long accountId : page) {
                for (var fact : mentorFacts) mentorRows.deleteAgain(accountId, fact);
            }
            afterId = page.getLast();
        }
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
