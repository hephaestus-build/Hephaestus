package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.onboarding;

import static com.slack.api.model.block.Blocks.actions;
import static com.slack.api.model.block.Blocks.divider;
import static com.slack.api.model.block.Blocks.header;
import static com.slack.api.model.block.Blocks.section;
import static com.slack.api.model.block.composition.BlockCompositions.markdownText;
import static com.slack.api.model.block.composition.BlockCompositions.plainText;
import static com.slack.api.model.block.element.BlockElements.asElements;
import static com.slack.api.model.block.element.BlockElements.button;

import com.slack.api.model.block.LayoutBlock;
import com.slack.api.model.block.composition.ConfirmationDialogObject;
import com.slack.api.model.view.View;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.mentoring.conversations.turn.ConversationAdmission;
import de.tum.cit.aet.hephaestus.mentoring.conversations.turn.ConversationRefusal;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.SlackHephaestusUiLinks;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.channel.SlackConsentBlocks;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation.SlackConversationIdentityResolver;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation.SlackConversationPosts;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackParticipantConsentRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.messaging.SlackInteractiveReplyAdapter;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.messaging.SlackMessageService.HomeView;
import de.tum.cit.aet.hephaestus.mentoring.spi.ConversationReadinessQuery;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true", matchIfMissing = false)
public class SlackAppHomeService {

    private static final Logger log = LoggerFactory.getLogger(SlackAppHomeService.class);

    public static final String ACTION_CHANNEL_MESSAGES_OPT_OUT = "channel_messages_opt_out";
    public static final String ACTION_CHANNEL_MESSAGES_OPT_IN = "channel_messages_opt_in";
    public static final String ACTION_OPEN_HEPHAESTUS = "open_hephaestus_ui";

    private final MessageTeams teams;
    private final SlackConversationIdentityResolver identityResolver;
    private final SlackParticipantConsentRepository participantConsentRepository;
    private final SlackMonitoredChannelRepository monitoredChannelRepository;
    private final ConversationReadinessQuery conversationReadinessQuery;
    private final ConversationAdmission conversationAdmission;
    private final SlackInteractiveReplyAdapter messageService;
    private final SlackOnboardingService onboardingService;
    private final SlackHephaestusUiLinks uiLinks;
    private final WorkspaceSummaryQuery workspaces;

    public SlackAppHomeService(
            MessageTeams teams,
            SlackConversationIdentityResolver identityResolver,
            SlackParticipantConsentRepository participantConsentRepository,
            SlackMonitoredChannelRepository monitoredChannelRepository,
            ConversationReadinessQuery conversationReadinessQuery,
            ConversationAdmission conversationAdmission,
            SlackInteractiveReplyAdapter messageService,
            SlackOnboardingService onboardingService,
            SlackHephaestusUiLinks uiLinks,
            WorkspaceSummaryQuery workspaces) {
        this.teams = teams;
        this.identityResolver = identityResolver;
        this.participantConsentRepository = participantConsentRepository;
        this.monitoredChannelRepository = monitoredChannelRepository;
        this.conversationReadinessQuery = conversationReadinessQuery;
        this.conversationAdmission = conversationAdmission;
        this.messageService = messageService;
        this.onboardingService = onboardingService;
        this.uiLinks = uiLinks;
        this.workspaces = workspaces;
    }

    public void onHomeOpened(long ws, String teamId, String slackUserId) {
        if (teamId == null || teamId.isBlank() || slackUserId == null || slackUserId.isBlank()) {
            return;
        }
        if (teams.findActive(ws).filter(team -> team.teamId().equals(teamId)).isEmpty()) {
            log.debug("slack.apphome: app_home_opened for team={} with no active connection — skipping", teamId);
            return;
        }

        publishHome(ws, teamId, slackUserId, null, ConnectionPurpose.WORK, () -> true);
    }

    /** Slack rejects a deferred refresh once a newer view replaces the one that initiated the withdrawal. */
    public void publishHome(
            long workspaceId,
            String teamId,
            String slackUserId,
            @Nullable String homeViewHash,
            ConnectionPurpose purpose,
            BooleanSupplier eligible) {
        messageService.publishHomeView(
                workspaceId,
                teamId,
                slackUserId,
                new HomeView(buildHomeView(workspaceId, teamId, slackUserId), homeViewHash),
                purpose,
                eligible);
    }

    View buildHomeView(long workspaceId, String teamId, String slackUserId) {
        List<LayoutBlock> blocks = new ArrayList<>();
        blocks.add(header(h -> h.text(plainText("Hephaestus"))));
        blocks.add(SlackConversationPosts.aiLabelBlocks(workspaces
                        .findById(workspaceId)
                        .map(WorkspaceSummaryQuery.WorkspaceSummary::displayName)
                        .orElse(null))
                .getFirst());
        boolean conversationReady = conversationReadinessQuery.isReady(workspaceId);
        // One account read first: an erasure that commits before the name read hides only the name, so the
        // account stays linked and admission still answers with its refusal.
        Optional<Long> accountId = identityResolver.resolveActiveAccountId(workspaceId, teamId, slackUserId);
        Optional<String> login = accountId.flatMap(identityResolver::displayName);
        Optional<ConversationRefusal> refusal = conversationReady
                ? accountId.flatMap(id -> conversationAdmission.refusal(
                        workspaceId,
                        id,
                        teams.findActive(workspaceId)
                                .map(team -> team.connection().connectionId())
                                .orElse(null)))
                : Optional.empty();
        boolean channelMessagesAllowed =
                !participantConsentRepository.blocksIngestion(workspaceId, teamId, slackUserId);
        long activeChannels = monitoredChannelRepository.countByWorkspaceIdAndSlackTeamIdAndConsentState(
                workspaceId, teamId, ConsentState.ACTIVE);

        blocks.addAll(overviewBlocks(new HomeOverviewState(
                conversationReady, accountId.isPresent(), login, refusal, channelMessagesAllowed, activeChannels)));
        blocks.addAll(openHephaestusBlocks(uiLinks.userSettingsUrl()));
        blocks.add(divider());
        blocks.addAll(channelMessageBlocks(channelMessagesAllowed));
        blocks.add(divider());

        if (accountId.isEmpty()) {
            blocks.addAll(onboardingService.linkCtaBlocks());
        }

        return View.builder().type("home").blocks(blocks).build();
    }

    List<LayoutBlock> overviewBlocks(HomeOverviewState state) {
        String conversationState;
        if (!state.conversationReady()) {
            conversationState = "Unavailable";
        } else if (state.refusal().isPresent()) {
            conversationState = switch (state.refusal().get()) {
                case PERSON_ERASED -> "Personal data erased";
                case NO_AI -> "Off for you";
                case CHOICE_REQUIRED -> "Choose your AI";
                case PAUSED -> "Paused by an instance admin";
                case OFF -> "Turned off by an admin";
                case UNAVAILABLE -> "Unavailable for your AI choice";
            };
        } else if (!state.linked()) {
            conversationState = "Check account access";
        } else {
            conversationState = "Enabled for you";
        }
        String accountState = state.login()
                .map(value -> "Linked as `" + value + "`")
                .orElse(state.linked() ? "Linked" : "No active linked workspace member");
        String activeChannelText =
                state.activeChannels() == 1 ? "1 active channel" : state.activeChannels() + " active channels";
        return List.of(
                section(s -> s.text(markdownText(leadText(state)))),
                section(s -> s.fields(List.of(
                        markdownText("*Hephaestus*\n"
                                + stateIcon(state.conversationReady()
                                        && state.linked()
                                        && state.refusal().isEmpty())
                                + " "
                                + conversationState),
                        markdownText("*Account*\n" + stateIcon(state.linked()) + " " + accountState),
                        markdownText("*Channel context*\n"
                                + stateIcon(state.channelMessagesAllowed() && state.activeChannels() > 0)
                                + " "
                                + (state.channelMessagesAllowed()
                                        ? "Allowed, " + activeChannelText
                                        : "Not allowed"))))),
                section(s ->
                        s.text(markdownText("*Context and privacy.* In the app, Hephaestus can use your linked work and"
                                + " messages you allow from monitored channels. These can include recent"
                                + " messages from before a channel was activated. In Slack, Hephaestus"
                                + " replies in direct messages. You can also read those replies in"
                                + " the app."))));
    }

    record HomeOverviewState(
            boolean conversationReady,
            boolean linked,
            Optional<String> login,
            Optional<ConversationRefusal> refusal,
            boolean channelMessagesAllowed,
            long activeChannels) {}

    private static List<LayoutBlock> openHephaestusBlocks(String url) {
        if (url == null || url.isBlank()) {
            return List.of();
        }
        return List.of(
                section(s ->
                        s.text(markdownText("*Account settings.* Use this Home tab to control how Hephaestus uses your"
                                + " Slack messages. Open Hephaestus to manage your sign-in, your connected"
                                + " accounts, and your research participation."))),
                actions(a -> a.elements(asElements(button(b -> b.text(plainText("Open account settings"))
                        .url(url)
                        .actionId(ACTION_OPEN_HEPHAESTUS)
                        .style("primary"))))));
    }

    private static String leadText(HomeOverviewState state) {
        if (!state.conversationReady()) {
            return "*Hephaestus unavailable.* Hephaestus is turned off or not set up for this workspace. You can still"
                    + " manage your privacy here.";
        }
        if (!state.linked()) {
            return "*Check your account access to use Hephaestus.* You need an active Hephaestus account that you"
                    + " linked to Slack. You also need a project identity in this workspace. You can still manage"
                    + " channel-message privacy here.";
        }
        if (state.refusal().isPresent()) {
            return state.refusal().get().userMessage();
        }
        return "*Your personal AI mentor.* Hephaestus gets to know you and helps you grow. In the Messages tab, ask"
                + " about your team's practices and ways of working. Ask in the app about your own work and feedback.";
    }

    private static String stateIcon(boolean ok) {
        return ok ? ":white_check_mark:" : ":warning:";
    }

    List<LayoutBlock> channelMessageBlocks(boolean allowed) {
        String status = allowed
                ? "*Channel-message context is allowed.* Hephaestus may use your messages in monitored channels to"
                        + " record checks on your private Practices page and to answer you in the app. Hephaestus"
                        + " may use your messages in answers for people who can read the thread in Hephaestus, and in"
                        + " reviews for people who wrote in it."
                        + " Until the channel gets a notice about who can read threads, readers must have posted in the"
                        + " thread. After that, other workspace members with linked Slack accounts and current channel"
                        + " access can read it too. Admins follow the same rules. If you turn this off, Hephaestus stops future use. It also deletes the messages already collected"
                        + " from you, and the checks and feedback about you that came from them."
                : "*Channel-message context is not allowed.* Hephaestus does not use your messages in monitored"
                        + " channels.";
        return List.of(
                section(s -> s.text(markdownText(status))),
                actions(a -> a.elements(asElements(
                        allowed
                                ? button(b -> b.text(plainText("Stop using my messages"))
                                        .actionId(ACTION_CHANNEL_MESSAGES_OPT_OUT)
                                        .value("false")
                                        .style("danger")
                                        .confirm(SlackConsentBlocks.channelMessageOptOutConfirm()))
                                : button(b -> b.text(plainText("Allow future messages"))
                                        .actionId(ACTION_CHANNEL_MESSAGES_OPT_IN)
                                        .value("true")
                                        .style("primary")
                                        .confirm(channelMessageOptInConfirm()))))));
    }

    private static ConfirmationDialogObject channelMessageOptInConfirm() {
        return ConfirmationDialogObject.builder()
                .title(plainText("Allow future channel messages?"))
                .text(plainText("Hephaestus can then use the new messages that you send in monitored channels."
                        + " Hephaestus does not restore deleted data."))
                .confirm(plainText("Allow future messages"))
                .deny(plainText("Cancel"))
                .build();
    }
}
