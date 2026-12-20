package de.tum.cit.aet.hephaestus.mentor.practices.feedback.delivery;

import de.tum.cit.aet.hephaestus.core.action.ActionKind;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.FeedbackRestoreCheck;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.command.CardCommandSettlement;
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
            CardCommandSettlement commands,
            FeedbackRestoreCheck restore) {
        return new FeedbackSendAdapter(ActionKind.DELIVER_FEEDBACK, sender, transactions, commands, restore);
    }

    @Bean
    FeedbackSendAdapter editFeedbackAdapter(
            FeedbackSendService sender, FeedbackSendTransactions transactions, CardCommandSettlement commands) {
        return new FeedbackSendAdapter(ActionKind.EDIT_FEEDBACK, sender, transactions, commands, null);
    }

    @Bean
    FeedbackSendAdapter retractFeedbackAdapter(
            FeedbackSendService sender, FeedbackSendTransactions transactions, CardCommandSettlement commands) {
        return new FeedbackSendAdapter(ActionKind.RETRACT_FEEDBACK, sender, transactions, commands, null);
    }
}
