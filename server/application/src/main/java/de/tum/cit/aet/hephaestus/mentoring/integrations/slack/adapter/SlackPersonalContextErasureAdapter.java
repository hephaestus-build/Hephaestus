package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.PortableField;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Section;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.mentoring.export.ConversationAccountErasure;
import de.tum.cit.aet.hephaestus.mentoring.export.ConversationContent;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackPersonalContextGrantRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspaceFacts;
import de.tum.cit.aet.hephaestus.workspaces.contract.Workspaces;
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
@ErasesColumns({"slack.personal_context_grant.account_id", "slack.personal_context_grant.slack_user_id"})
public class SlackPersonalContextErasureAdapter implements ConversationContent, ConversationAccountErasure {
    private final SlackPersonalContextGrantRepository grants;
    private final Workspaces workspaces;

    @Override
    @Transactional
    public void eraseAccount(long accountId) {
        var _ = grants.deleteByAccountId(accountId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Section> sections(long accountId, ObjectMapper mapper) {
        return List.of(new Section(PortableField.SLACK_PERSONAL_CONTEXT, mapper.valueToTree(grants(accountId))));
    }

    private List<Grant> grants(long accountId) {
        return grants.findByAccountId(accountId).stream()
                .map(grant -> new Grant(
                        workspaces
                                .find(grant.getWorkspaceId())
                                .map(WorkspaceFacts::displayName)
                                .orElse(null),
                        grant.getTeamId(),
                        grant.getTermsVersion(),
                        grant.getGrantedAt(),
                        grant.getRevokedAt()))
                .toList();
    }

    /**
     * Name the Slack team but omit the Slack user ID. The grant must not bring back an identity the person unlinked.
     *
     * @param revokedAt when the person or Hephaestus ended the grant, or null while it is on
     */
    public record Grant(
            @Nullable String workspace,
            String slackTeamId,
            int termsVersion,
            Instant grantedAt,
            @Nullable Instant revokedAt) {}
}
