package de.tum.cit.aet.hephaestus.integration.slack.onboarding;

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
import de.tum.cit.aet.hephaestus.agent.conversation.turn.ConversationAdmission;
import de.tum.cit.aet.hephaestus.agent.conversation.turn.ConversationRefusal;
import de.tum.cit.aet.hephaestus.core.auth.spi.AccountSummaryQuery;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.slack.SlackHephaestusUiLinks;
import de.tum.cit.aet.hephaestus.integration.slack.channel.SlackConsentBlocks;
import de.tum.cit.aet.hephaestus.integration.slack.conversation.SlackConversationIdentityResolver;
import de.tum.cit.aet.hephaestus.integration.slack.conversation.SlackConversationPosts;
import de.tum.cit.aet.hephaestus.integration.slack.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.integration.slack.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.integration.slack.domain.SlackParticipantConsentRepository;
import de.tum.cit.aet.hephaestus.integration.slack.events.SlackWorkspaceResolver;
import de.tum.cit.aet.hephaestus.integration.slack.messaging.SlackInteractiveReplyAdapter;
import de.tum.cit.aet.hephaestus.practices.spi.ConversationReadinessQuery;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceSummaryQuery;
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

    private final SlackWorkspaceResolver workspaceResolver;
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
            SlackWorkspaceResolver workspaceResolver,
            SlackConversationIdentityResolver identityResolver,
            SlackParticipantConsentRepository participantConsentRepository,
            SlackMonitoredChannelRepository monitoredChannelRepository,
            ConversationReadinessQuery conversationReadinessQuery,
            ConversationAdmission conversationAdmission,
            SlackInteractiveReplyAdapter messageService,
            SlackOnboardingService onboardingService,
            SlackHephaestusUiLinks uiLinks,
            WorkspaceSummaryQuery workspaces) {
        this.workspaceResolver = workspaceResolver;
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

    public void onHomeOpened(String teamId, String slackUserId) {
        if (teamId == null || teamId.isBlank() || slackUserId == null || slackUserId.isBlank()) {
            return;
        }
        Optional<Long> workspaceId = workspaceResolver.resolveWorkspaceId(teamId);
        if (workspaceId.isEmpty()) {
            log.debug("slack.apphome: app_home_opened for team={} with no active connection — skipping", teamId);
            return;
        }
        long ws = workspaceId.get();
        publishHome(ws, teamId, slackUserId, null, () -> true);
    }

    /** Slack rejects a deferred refresh once a newer view replaces the one that initiated the withdrawal. */
    public void publishHome(
            long workspaceId,
            String teamId,
            String slackUserId,
            @Nullable String homeViewHash,
            BooleanSupplier eligible) {
        messageService.publishHomeView(
                workspaceId,
                teamId,
                slackUserId,
                buildHomeView(workspaceId, teamId, slackUserId),
                homeViewHash,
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
        Optional<AccountSummaryQuery.AccountSummary> developer =
                identityResolver.resolveDeveloper(workspaceId, teamId, slackUserId);
        Optional<String> login = developer.map(AccountSummaryQuery.AccountSummary::displayName);
        // An erasure that commits after the resolver read hides the summary, yet the account stays linked and refused.
        Optional<Long> accountId = developer.map(AccountSummaryQuery.AccountSummary::id)
                .or(() -> identityResolver.resolveActiveAccountId(workspaceId, teamId, slackUserId));
        Optional<ConversationRefusal> refusal = conversationReady
                ? accountId.flatMap(id -> conversationAdmission.refusal(workspaceId, id))
                : Optional.empty();
        boolean channelMessagesAllowed =
                !participantConsentRepository.existsByWorkspaceIdAndSlackUserIdAndIngestionOptedOutTrue(
                        workspaceId, slackUserId);
        long activeChannels =
                monitoredChannelRepository.countByWorkspaceIdAndConsentState(workspaceId, ConsentState.ACTIVE);

        blocks.addAll(overviewBlocks(
                new HomeOverviewState(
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
                section(
                        s -> s.text(
                                markdownText(
                                        "*Context and privacy.* Hephaestus can use your linked project work and new messages you send in monitored channels. It does not read channel history from before the channel was activated. In Slack, Hephaestus replies in direct messages. You can also read those replies in the app."))));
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
                section(
                        s -> s.text(
                                markdownText(
                                        "*Account settings.* Use this Home tab to control how Hephaestus uses your Slack messages. Open Hephaestus to manage your sign-in, your connected accounts, the weekly digest, and your research participation."))),
                actions(a -> a.elements(asElements(button(b -> b.text(plainText("Open account settings"))
                        .url(url)
                        .actionId(ACTION_OPEN_HEPHAESTUS)
                        .style("primary"))))));
    }

    private static String leadText(HomeOverviewState state) {
        if (!state.conversationReady()) {
            return "*Hephaestus unavailable.* Hephaestus is turned off or not set up for this workspace. You can still manage your privacy here.";
        }
        if (!state.linked()) {
            return "*Check your account access to use Hephaestus.* You need an active Hephaestus account that you linked to Slack. You also need a project identity in this workspace. You can still manage channel-message privacy here.";
        }
        if (state.refusal().isPresent()) {
            return state.refusal().get().userMessage();
        }
        return "*Get better at the work you already do.* Hephaestus is an AI mentor that helps you grow in the engineering practices your team values. In the Messages tab, ask about your feedback, PRs, reviews, issues, or team ways of working. Hephaestus replies in Slack direct messages, and you can also read the replies in the app.";
    }

    private static String stateIcon(boolean ok) {
        return ok ? ":white_check_mark:" : ":warning:";
    }

    List<LayoutBlock> channelMessageBlocks(boolean allowed) {
        String status = allowed
                ? "*Channel-message context is allowed.* Hephaestus may use the new messages that you send in monitored channels as context for your private feedback and for Hephaestus’s answers. If you turn this off, Hephaestus stops future use and deletes the channel-message data that it collected from you."
                : "*Channel-message context is not allowed.* Hephaestus does not use your messages in monitored channels.";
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
                .text(
                        plainText(
                                "Hephaestus can then use the new messages that you send in monitored channels. Hephaestus does not restore deleted data."))
                .confirm(plainText("Allow future messages"))
                .deny(plainText("Cancel"))
                .build();
    }
}
