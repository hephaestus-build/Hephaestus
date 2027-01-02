package de.tum.cit.aet.hephaestus.context.integrations.slack.privacy.messaging;

import de.tum.cit.aet.hephaestus.context.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackSendException;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.MissingCredentialKeyException;
import java.time.Duration;
import java.util.Set;
import java.util.function.BooleanSupplier;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Deletes the Slack message that a reply locator names. It logs neither the locator nor any message. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true", matchIfMissing = false)
@RequiredArgsConstructor
class SlackReplyDeletionAdapter implements SlackReplyDeletion {
    // channel_not_found is not here: the app may only have lost sight of a private channel (#5447 C1).
    private static final Set<String> GONE = Set.of("message_not_found");
    private static final Set<String> NOT_SENT = Set.of("restore_hold", "not_admitted");

    private final SlackMessageService messages;

    @Override
    public Outcome delete(long workspaceId, String locator, BooleanSupplier admitAtSend) {
        var named = MESSAGE.matcher(locator);
        if (!named.matches()) return new Outcome.NotDeletable("invalid_locator");
        try {
            messages.deleteOwnMessage(
                    workspaceId,
                    named.group("team"),
                    named.group("channel"),
                    named.group("ts"),
                    ConnectionPurpose.PERSON_ERASURE,
                    admitAtSend);
            return new Outcome.Deleted();
        } catch (SlackSendException failed) {
            String code = failed.slackError();
            if (GONE.contains(code))
                return named.group("unrecorded") == null ? new Outcome.AlreadyGone() : new Outcome.NotDeletable(code);
            if (failed.retryAfterMillis() != SlackSendException.NO_WAIT_NAMED) {
                return new Outcome.Transient(code, Duration.ofMillis(failed.retryAfterMillis()));
            }
            return failed.isRefusedForNow() || failed.isOutcomeUnknown() || NOT_SENT.contains(code)
                    ? new Outcome.Transient(code, null)
                    : new Outcome.NotDeletable(code);
        } catch (CredentialUnreadableException unreadable) {
            return new Outcome.NotDeletable("credential_unreadable");
        } catch (MissingCredentialKeyException missing) {
            // An operator restores the key, and the same token reads again.
            return new Outcome.Transient("credential_key_missing", null);
        }
    }
}
