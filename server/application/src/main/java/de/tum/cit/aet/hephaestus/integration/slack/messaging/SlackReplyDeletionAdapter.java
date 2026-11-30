package de.tum.cit.aet.hephaestus.integration.slack.messaging;

import de.tum.cit.aet.hephaestus.core.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.core.security.MissingCredentialKeyException;
import de.tum.cit.aet.hephaestus.integration.core.connection.CredentialUnreadableException;
import java.time.Duration;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Deletes the Slack message that a reply locator names. It logs neither the locator nor any message. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true", matchIfMissing = false)
@RequiredArgsConstructor
class SlackReplyDeletionAdapter implements SlackReplyDeletion {
    // The one form that names a message: slack:<team>/<channel>/<ts>?question=<entry id>.
    private static final Pattern LOCATOR = Pattern.compile(
            "slack:(?<team>[A-Z0-9]+)/(?<channel>[A-Z0-9]+)/(?<ts>[0-9]+\\.[0-9]+)\\?question=[0-9a-f-]{36}");
    private static final Set<String> GONE = Set.of("message_not_found", "channel_not_found");
    // Slack can answer a throttle without HTTP 429; the other two sent nothing.
    private static final Set<String> LATER =
            Set.of("ratelimited", "rate_limited", "silent_mode_engaged", "not_admitted");

    private final SlackMessageService messages;

    @Override
    public Outcome delete(long workspaceId, String locator, BooleanSupplier admitAtSend) {
        var named = LOCATOR.matcher(locator);
        if (!named.matches()) return new Outcome.NotDeletable("invalid_locator");
        try {
            messages.deleteOwnMessage(
                    workspaceId, named.group("team"), named.group("channel"), named.group("ts"), admitAtSend);
            return new Outcome.Deleted();
        } catch (SlackSendException failed) {
            String code = failed.slackError();
            if (GONE.contains(code)) return new Outcome.AlreadyGone();
            if (failed.isRateLimited()) {
                return new Outcome.Transient(code, Duration.ofMillis(failed.retryAfterMillis()));
            }
            return failed.isOutcomeUnknown() || LATER.contains(code)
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
