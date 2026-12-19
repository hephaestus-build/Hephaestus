package de.tum.cit.aet.hephaestus.accounts.core.auth.spi;

import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The account's grants to use its personal context in the direct messages of Slack apps (ADR 0161), in every workspace,
 * revoked ones included (GDPR Art. 15(1)). A grant names the Slack team, never the Slack user: a person that unlinked
 * a Slack account has no link to that identity left, and the export does not bring it back.
 */
public interface AccountPersonalContextExport {
    List<Grant> grants(long accountId);

    /** @param revokedAt when the person or Hephaestus ended the grant; null while it is on */
    record Grant(
            @Nullable String workspace,
            String slackTeamId,
            int termsVersion,
            Instant grantedAt,
            @Nullable Instant revokedAt) {}
}
