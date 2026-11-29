package de.tum.cit.aet.hephaestus.conversation.adapter;

import de.tum.cit.aet.hephaestus.conversation.TeamMessageExportRepository;
import de.tum.cit.aet.hephaestus.core.auth.spi.AccountTeamMessageExport;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class TeamMessageExportAdapter implements AccountTeamMessageExport {
    private final TeamMessageExportRepository messages;

    @Override
    public List<Message> messages(long accountId) {
        return messages.findOwnTeamMessages(accountId);
    }
}
