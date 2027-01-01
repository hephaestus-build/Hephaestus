package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackSendState;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditSnapshot;

/** The send that a delivery recheck queues again. It names no words, people or provider references. */
record FeedbackDeliveryRecheckSnapshot(
        FeedbackSendAction action, FeedbackSendState state, int attempts, int unknownCopies, boolean withdrawn)
        implements ConfigAuditSnapshot {}
