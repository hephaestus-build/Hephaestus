package de.tum.cit.aet.hephaestus.context.integrations.slack.commands;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionDeclaration;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionDeclaration.Account;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionDeclaration.Asked;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionDeclaration.Change;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionDeclaration.On;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionDeclaration.Proof;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionDeclaration.Whose;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionName;
import de.tum.cit.aet.hephaestus.context.commands.declared.ToolActions;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

/** Server actions that use the installed bot. The integration declares the actions of a session. */
@Component
public class SlackActions implements ToolActions {
    private static final String THREAD = "slack.thread";

    /** A channel is a place and no work, so no descriptor registers this kind. */
    private static final String CHANNEL = "chat.channel";

    @Override
    public IntegrationKind tool() {
        return IntegrationKind.SLACK;
    }

    @Override
    public List<ActionDeclaration> actions() {
        return List.of(
                new ActionDeclaration(
                        new ActionName("SLACK_REMOVE"),
                        "Remove a reply",
                        "Deletes a reply of Hephaestus when a person asks to erase their data.",
                        new On(Set.of(THREAD), "message", Whose.ANY),
                        Set.of(Account.APP),
                        new Asked.ByServer("a request to erase personal data"),
                        List.of(),
                        Set.of("chat:write"),
                        Change.NONE,
                        new Proof.NativeId(true),
                        null,
                        Set.of("message", "message_im"),
                        "The reply is no longer in Slack."),
                new ActionDeclaration(
                        new ActionName("SLACK_NOTICE"),
                        "Direct message",
                        "Tells a person why Hephaestus does not answer, or how to link their account.",
                        new On(Set.of(THREAD), "direct message", Whose.ANY),
                        Set.of(Account.APP),
                        new Asked.ByServer("a message that Hephaestus cannot answer"),
                        List.of(),
                        Set.of("chat:write", "im:write"),
                        Change.NONE,
                        new Proof.Marker(),
                        null,
                        Set.of("message_im"),
                        "A direct message of the app."),
                new ActionDeclaration(
                        new ActionName("SLACK_CONSENT"),
                        "Message",
                        "Announces in a channel that Hephaestus reads it from now on.",
                        new On(Set.of(CHANNEL), "channel", Whose.ANY),
                        Set.of(Account.APP),
                        new Asked.ByServer("the setup of the channel by a workspace admin"),
                        List.of(),
                        Set.of("chat:write"),
                        Change.NONE,
                        new Proof.Marker(),
                        null,
                        Set.of("message"),
                        "A message of the app in the channel."),
                new ActionDeclaration(
                        new ActionName("SLACK_JOIN"),
                        "Join channel",
                        "Joins a public channel that a workspace admin registered.",
                        new On(Set.of(CHANNEL), "channel", Whose.ANY),
                        Set.of(Account.APP),
                        new Asked.ByServer("the setup of the channel by a workspace admin"),
                        List.of(),
                        Set.of("channels:join"),
                        Change.NONE,
                        new Proof.State(true),
                        null,
                        Set.of("member_joined_channel"),
                        "The app is a member of the channel."));
    }
}
