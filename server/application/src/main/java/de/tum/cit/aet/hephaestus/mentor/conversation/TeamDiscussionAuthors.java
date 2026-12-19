package de.tum.cit.aet.hephaestus.mentor.conversation;

import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.workspaces.project.spi.ProjectTeams;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Who wrote the messages of a team discussion page, and which of them still belong to the team. */
@Component
@RequiredArgsConstructor
class TeamDiscussionAuthors {

    private final AccountDirectory accounts;
    private final ProjectTeams teams;

    /**
     * Reads the account of each author, and the team's current members when the page shows a message by a person. An
     * author outside the current members reads as a former member.
     */
    Authors read(long workspaceId, UUID teamId, Set<Long> authorIds, boolean pageHasAuthors) {
        var views = authorIds.isEmpty() ? Map.<Long, AccountDirectory.AccountView>of() : accounts.findAll(authorIds);
        var current = pageHasAuthors ? Set.copyOf(teams.currentMemberAccounts(workspaceId, teamId)) : Set.<Long>of();
        return new Authors(views, current);
    }

    record Authors(Map<Long, AccountDirectory.AccountView> views, Set<Long> current) {}
}
