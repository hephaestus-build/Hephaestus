package de.tum.cit.aet.hephaestus.conversation.adapter;

import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.AccountTeamMessageExport;
import de.tum.cit.aet.hephaestus.conversation.TeamMessageExportRepository;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceSummaryQuery;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class TeamMessageExportAdapter implements AccountTeamMessageExport {
    private final TeamMessageExportRepository messages;
    private final WorkspaceSummaryQuery workspaces;

    @Override
    public List<Message> messages(long accountId) {
        var written = messages.findOwnTeamMessages(accountId);
        var named = workspaces.findAllByIds(written.stream()
                .map(TeamMessageExportRepository.OwnTeamMessage::workspaceId)
                .distinct()
                .toList());
        return written.stream()
                .map(message -> new Message(
                        // A message goes with its workspace, so every one that was read has its workspace.
                        Objects.requireNonNull(named.get(message.workspaceId())).slug(),
                        message.reviewId(),
                        message.text(),
                        message.writtenAt()))
                .toList();
    }
}
