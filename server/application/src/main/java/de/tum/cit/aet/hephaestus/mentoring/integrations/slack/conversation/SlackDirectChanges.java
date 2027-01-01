package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.NativeId;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.mentoring.sessions.PersonalMessagePlaces;
import de.tum.cit.aet.hephaestus.mentoring.sessions.ToolDisconnects;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Keeps a content-free record so that a restore can repeat a removal. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class SlackDirectChanges {
    private final PrivacyJournal journal;
    private final ToolDisconnects sources;
    private final Clock clock;
    private final PersonalMessagePlaces places;

    public enum Change {
        EDIT,
        FORGET_EDIT,
        DELETE
    }

    @Transactional
    public void changed(long workspace, String team, String channel, String message, Change change) {
        var now = clock.instant();
        journal.record(
                PrivacyJournalKind.SLACK_MESSAGE_CHANGED,
                Map.of(
                        "workspaceId",
                        workspace,
                        "slackTeamId",
                        new NativeId(team),
                        "channelId",
                        new NativeId(channel),
                        "message",
                        new NativeId(message),
                        "through",
                        now,
                        "change",
                        change == Change.DELETE ? "DELETED" : "EDITED"));
        if (change != Change.EDIT) {
            places.withdraw(workspace, team, channel, message);
            sources.forgetMessage(workspace, team, channel, message, now);
        }
    }
}
