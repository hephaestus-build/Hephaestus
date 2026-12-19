/**
 * How Hephaestus turns run, between the conversation ledger and the conversation sandbox that runs
 * them.
 *
 * <ul>
 *   <li>{@code turn/}: admission ({@code ConversationAdmission}), billing and
 *       conversational feedback delivery when a turn ends
 *       ({@code ConversationTurnCompletion}), and the run reaper
 *       ({@code AgentRunReaper}).</li>
 *   <li>{@code host/}: what every server serves the conversation sandbox: the context and the endpoints
 *       its driver calls with the run's claim ({@code ConversationTurns}).</li>
 * </ul>
 *
 * <p>Turn cost is derived from the admission-frozen {@code LlmPriceSnapshot} — the single pricing
 * authority shared with the usage ledger in {@code agent.usage}; there is no separate pricing table.
 */
@NullMarked
package de.tum.cit.aet.hephaestus.mentor.agent.conversation;

import org.jspecify.annotations.NullMarked;
