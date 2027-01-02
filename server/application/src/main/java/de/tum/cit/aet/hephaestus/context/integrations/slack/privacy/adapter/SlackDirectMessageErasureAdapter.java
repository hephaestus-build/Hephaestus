package de.tum.cit.aet.hephaestus.context.integrations.slack.privacy.adapter;

import de.tum.cit.aet.hephaestus.context.integrations.slack.access.domain.SlackDirectMessageGrants;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceFacts;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationAccountErasure;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationContent;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.PortableField;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.Section;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/** Erases a person's grants with their account, and puts them in the account's own export. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@ErasesColumns({"slack.direct_message_grant.account_id", "slack.direct_message_grant.slack_user_id"})
public class SlackDirectMessageErasureAdapter implements ConversationContent, ConversationAccountErasure {
    private final SlackDirectMessageGrants grants;
    private final Workspaces workspaces;

    @Override
    @Transactional
    public void eraseAccount(long accountId) {
        var _ = grants.deleteByAccountId(accountId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Section> sections(long accountId, ObjectMapper mapper) {
        return List.of(new Section(PortableField.SLACK_DIRECT_MESSAGES, mapper.valueToTree(grants(accountId))));
    }

    private List<Grant> grants(long accountId) {
        return grants.findByAccountId(accountId).stream()
                .map(grant -> new Grant(
                        workspaces
                                .find(grant.workspaceId())
                                .map(WorkspaceFacts::displayName)
                                .orElse(null),
                        grant.grantedAt()))
                .toList();
    }

    public record Grant(@Nullable String workspace, Instant grantedAt) {}
}
