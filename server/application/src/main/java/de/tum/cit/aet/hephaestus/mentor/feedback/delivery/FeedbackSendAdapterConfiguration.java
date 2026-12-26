package de.tum.cit.aet.hephaestus.mentor.feedback.delivery;

import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackRestoreCheck;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The adapters of a feedback's sends to its work: each kind of send is its own action kind. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnServerRole
class FeedbackSendAdapterConfiguration {

    @Bean
    FeedbackSendAdapter deliverFeedbackAdapter(
            FeedbackSendService sender,
            FeedbackSendTransactions transactions,
            FeedbackRepository feedback,
            ActiveConnections sources,
            FeedbackRestoreCheck restore) {
        return new FeedbackSendAdapter(ActionKind.DELIVER_FEEDBACK, sender, transactions, feedback, sources, restore);
    }

    @Bean
    FeedbackSendAdapter editFeedbackAdapter(
            FeedbackSendService sender,
            FeedbackSendTransactions transactions,
            FeedbackRepository feedback,
            ActiveConnections sources) {
        return new FeedbackSendAdapter(ActionKind.EDIT_FEEDBACK, sender, transactions, feedback, sources, null);
    }

    @Bean
    FeedbackSendAdapter retractFeedbackAdapter(
            FeedbackSendService sender,
            FeedbackSendTransactions transactions,
            FeedbackRepository feedback,
            ActiveConnections sources) {
        return new FeedbackSendAdapter(ActionKind.RETRACT_FEEDBACK, sender, transactions, feedback, sources, null);
    }
}
