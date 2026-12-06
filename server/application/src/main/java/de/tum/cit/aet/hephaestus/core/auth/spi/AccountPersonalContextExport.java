package de.tum.cit.aet.hephaestus.core.auth.spi;

import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The account's grants to use its personal context in the direct messages of Slack apps (ADR 0161), in every workspace,
 * revoked ones included (GDPR Art. 15(1)).
 */
public interface AccountPersonalContextExport {
    List<Grant> grants(long accountId);

    /** @param revokedAt when the person or Hephaestus ended the grant; null while it is on */
    record Grant(
            @Nullable String workspace,
            String slackTeamId,
            String slackUserId,
            int termsVersion,
            Instant grantedAt,
            @Nullable Instant revokedAt) {}
}
