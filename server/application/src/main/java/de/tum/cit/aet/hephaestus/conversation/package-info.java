/**
 * Conversation module: the Hephaestus conversation ledger. It owns the conversations, their append-only entries and the turns
 * that answer them, and the domain rules on them. It knows nothing about how a turn runs.
 *
 * <h2>Split with the conversation runtime</h2>
 * Admission, billing and conversational feedback delivery live in the conversation runtime. It runs the turns and
 * calls this module.
 *
 * <h2>Key entry points</h2>
 * <ul>
 *   <li>{@link ConversationService}: main conversations and threads</li>
 *   <li>{@link ConversationEntryService}: appends, votes, edits, redaction, search</li>
 *   <li>{@link ConversationTurnService}: submission, claim, lease, end, stop</li>
 *   <li>{@link ConversationContextPathBuilder}: the Pi session path of a turn</li>
 *   <li>{@link ConversationLedgerEvents}: what changed, published inside the write</li>
 * </ul>
 *
 * <h2>Team place</h2>
 * The review discussions of a project team live beside the personal conversation (ADR 0165):
 * {@link TeamThread} and
 * {@link TeamMessage}. Their tables name a project team, which is the reason for
 * the {@code project::spi} edge. What a mentor message rests on is a
 * {@link TeamMessageSource}. Another module writes Hephaestus's messages
 * through {@code spi/TeamPlacePosts}.
 * A member's question is stored here, and {@code spi/TeamQuestionAnswers} opens the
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
