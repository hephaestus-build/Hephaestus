package de.tum.cit.aet.hephaestus.delivery.provider.slack;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.delivery.declared.ActionDeclaration;
import de.tum.cit.aet.hephaestus.delivery.declared.ActionDeclaration.Account;
import de.tum.cit.aet.hephaestus.delivery.declared.ActionDeclaration.Asked;
import de.tum.cit.aet.hephaestus.delivery.declared.ActionDeclaration.Change;
import de.tum.cit.aet.hephaestus.delivery.declared.ActionDeclaration.On;
import de.tum.cit.aet.hephaestus.delivery.declared.ActionDeclaration.Proof;
import de.tum.cit.aet.hephaestus.delivery.declared.ActionDeclaration.Whose;
import de.tum.cit.aet.hephaestus.delivery.declared.ActionName;
import de.tum.cit.aet.hephaestus.delivery.declared.ToolActions;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * What Hephaestus does in Slack. The app acts as its bot user, and Hephaestus holds no token of a person. Each scope and
 * event is as the Slack documentation states it. Slack has no resolved state for a thread, so no action sets one.
 *
 * <p>No session writes in a channel: the notice that each monitored channel gets says that Hephaestus will not reply there.
 * A reaction needs the scope {@code reactions:write}, which the app does not ask for.
 */
@Component
public class SlackActions implements ToolActions {
    private static final ItemKind THREAD = new ItemKind("chat.thread");

    /** A channel is a place and no work, so no descriptor registers this kind. */
    private static final ItemKind CHANNEL = new ItemKind("chat.channel");

    @Override
    public IntegrationKind tool() {
        return IntegrationKind.SLACK;
    }

    @Override
    public List<ActionDeclaration> actions() {
        return List.of(
                new ActionDeclaration(
                        new ActionName("SLACK_POST"),
                        "Message",
                        "Answers in the direct message or in the thread of the question.",
                        new On(Set.of(THREAD), "thread", Whose.ANY),
                        Set.of(Account.APP),
                        new Asked.ByServer("the conversation of a person with Hephaestus"),
                        List.of(),
                        Set.of("chat:write", "im:write"),
                        // The same action deletes the answer when its question is deleted or its person is erased.
                        Change.of(null, "SLACK_POST"),
                        new Proof.Marker(),
                        null,
                        Set.of("message", "message_im"),
                        "A message of the app, as a reply in the same thread where the question is in one."),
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
