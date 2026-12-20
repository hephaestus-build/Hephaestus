package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorEffectRepository.Receipt;
import de.tum.cit.aet.hephaestus.mentor.spi.Binding;
import de.tum.cit.aet.hephaestus.mentor.spi.EffectKind;
import de.tum.cit.aet.hephaestus.mentor.spi.ReplyCoverage;
import de.tum.cit.aet.hephaestus.mentor.spi.RetractReason;
import de.tum.cit.aet.hephaestus.mentor.spi.Route;
import de.tum.cit.aet.hephaestus.mentor.spi.Transport;
import java.util.Objects;
import java.util.UUID;

/**
 * The delivery keys of the mentor's effects (MENTOR-B I-1). Each Slack key comes from the source key of the question,
 * never from a request id, so a question that a recovery scan ingests again repeats no effect.
 */
final class MentorEffectKeys {
    private MentorEffectKeys() {}

    /** {@code slack:<team>:<channel>:<ts>}: the Slack question that an effect on {@code route} is about. */
    static String sourceKey(Route route) {
        return "slack:" + route.teamId() + ":" + route.channelId() + ":" + route.sourceTs();
    }

    /** The receipt's delivery key: Slack team, DM channel, {@code RECEIPT}, source key. */
    static String receiptKey(Route route) {
        return DeliveryKeys.key(
                DeliveryKeys.Kind.SLACK,
                route.workspaceId(),
                route.teamId(),
                route.channelId(),
                "RECEIPT",
                sourceKey(route));
    }

    /**
     * The delivery key of a question's terminal effect. An answer keys on the sources that it covers, here the one
     * source of its request; the continuation and the failure line cover nothing and name their kind.
     */
    static String terminalKey(EffectKind kind, Route route) {
        String team = route.teamId();
        String dm = route.channelId();
        String source = sourceKey(route);
        long workspace = route.workspaceId();
        return switch (kind) {
            case ANSWER -> DeliveryKeys.key(DeliveryKeys.Kind.SLACK, workspace, team, dm, source);
            // The app pointer is one post, part 0.
            case CONTINUATION ->
                DeliveryKeys.key(DeliveryKeys.Kind.SLACK, workspace, team, dm, "CONTINUATION", source, "0");
            case TERMINAL_FAILURE -> DeliveryKeys.key(DeliveryKeys.Kind.SLACK, workspace, team, dm, "FAILURE", source);
            case RECEIPT, RETENTION_NOTICE, UNPROMPTED_NOTICE, RETRACT ->
                throw new IllegalArgumentException(kind + " is not a terminal effect");
        };
    }

    /**
     * The retention notice's delivery key: its cause, the person on the binding, and the DM. A re-armed notice takes the
     * same key, as it may stand for an earlier post.
     */
    static String noticeKey(long account, Binding binding, String dm) {
        return DeliveryKeys.key(
                DeliveryKeys.Kind.NOTIFY,
                binding.workspaceId(),
                "retention:" + account + ":" + binding.connectionId(),
                dm);
    }

    /**
     * An unprompted notice's delivery key: its cause, the caller's decision, and the person's DM by user, because the
     * notice may open the DM.
     */
    static String unpromptedKey(MentorEffects.UnpromptedNotice notice) {
        Binding binding = notice.binding();
        return DeliveryKeys.key(
                DeliveryKeys.Kind.NOTIFY,
                binding.workspaceId(),
                "unprompted:" + notice.account() + ":" + notice.key(),
                "dm-user:" + binding.teamId() + ":" + notice.nativeUserId());
    }

    /**
     * The key of the retract that removes {@code original} for {@code reason}. The reasons have their own keys, because
     * an erasure must still remove a post that a deleted question's retract left as too old.
     */
    static String retractKey(UUID original, RetractReason reason) {
        return switch (reason) {
            case ERASURE -> "retract:" + original;
            case QUESTION_DELETED -> "retract:question:" + original;
        };
    }

    /** The answer's coverage source: the request's question, by its source key. */
    static ReplyCoverage.Source source(MentorRequest request, Route route) {
        return new ReplyCoverage.Source(
                sourceKey(route), Objects.requireNonNull(request.getAccountId()), request.getId());
    }

    /** The route that a question's receipt keeps for its terminal effect. */
    static Route route(Receipt receipt) {
        return new Route(
                Transport.valueOf(receipt.getTransport()),
                receipt.getRouteTeam(),
                receipt.getRouteChannel(),
                receipt.getRouteOutboundParent(),
                receipt.getRouteSourceTs(),
                receipt.getWorkspaceId(),
                receipt.getRouteConnection(),
                receipt.getRouteLinkedAccount(),
                receipt.getRouteNativeAsker());
    }

    /**
     * The terminal effects and the unprompted notices of a person on a binding share one lane, so they are sent one at
     * a time, in the order of their action ids, which follows the write order only while the replicas' clocks agree. A
     * receipt has its own lane: its delay must not hold an answer back.
     */
    static String lane(long account, long binding) {
        return "mentor-effect:" + binding + ":" + account;
    }

    /**
     * The retention notice has a lane of its own. An answer waits for the delivered notice through its proof, which
     * defers it. Ids made by two replicas' clocks can put an answer first in a shared lane, and an answer that waits
     * there would hold back the notice it waits for.
     */
    static String noticeLane(long account, long binding) {
        return "mentor-notice:" + binding + ":" + account;
    }
}
