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
 *   <li>{@link ConversationContextPathBuilder}: the entries that a summary replaces</li>
 *   <li>{@link ConversationLedgerEvents}: what changed, published inside the write</li>
 * </ul>
 */
@NamedInterface("conversation")
@NullMarked
package de.tum.cit.aet.hephaestus.mentoring.conversation;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;
