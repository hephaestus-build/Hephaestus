/**
 * Conversation module: the Hephaestus conversation ledger. It owns the conversations, their append-only entries and the turns
 * that answer them, and the domain rules on them. It knows nothing about how a turn runs.
 *
 * <h2>Split with {@code agent/conversation/}</h2>
 * Admission, billing, conversational feedback delivery and the runtime that runs a turn live in
 * {@link de.tum.cit.aet.hephaestus.agent.conversation}, which calls this module. The split mirrors
 * {@code practices/} ↔ {@code agent/practice/}.
 *
 * <h2>Key entry points</h2>
 * <ul>
 *   <li>{@link de.tum.cit.aet.hephaestus.conversation.ConversationService}: main conversations and threads</li>
 *   <li>{@link de.tum.cit.aet.hephaestus.conversation.ConversationEntryService}: appends, votes, edits, redaction, search</li>
 *   <li>{@link de.tum.cit.aet.hephaestus.conversation.ConversationTurnService}: submission, claim, lease, end, stop</li>
 *   <li>{@link de.tum.cit.aet.hephaestus.conversation.ConversationContextPathBuilder}: the Pi session path of a turn</li>
 *   <li>{@link de.tum.cit.aet.hephaestus.conversation.ConversationLedgerEvents}: what changed, published inside the write</li>
 * </ul>
 *
 * <h2>Team place</h2>
 * The review discussions of a project team live beside the personal conversation (ADR 0165):
 * {@link de.tum.cit.aet.hephaestus.conversation.TeamThread} and
 * {@link de.tum.cit.aet.hephaestus.conversation.TeamMessage}. Their tables name a project team, which is the reason for
 * the {@code project::spi} edge. What a mentor message rests on is a
 * {@link de.tum.cit.aet.hephaestus.conversation.TeamMessageSource}. Another module writes Hephaestus's messages
 * through {@link de.tum.cit.aet.hephaestus.conversation.spi.TeamPlacePosts}.
 * A member's question is stored here, and {@link de.tum.cit.aet.hephaestus.conversation.spi.TeamQuestionAnswers} opens the
 * request that answers it.
 */
@ApplicationModule(
        displayName = "Conversation",
        allowedDependencies = {
            "core",
            "core::action",
            "accounts::auth-spi",
            "core::event",
            "core::exception",
            "core::person-data",
            "core::runtime",
            "core::security",
            "core::team-redaction",
            "core::web",
            "evidence",
            "integration.core::items",
            "integration.core::spi",
            "practices::spi",
            "practices::weekly-digest",
            "project::spi",
            "workspace::context",
            "workspace::spi",
        })
@NullMarked
package de.tum.cit.aet.hephaestus.conversation;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
