/**
 * Conversation module: what the app shows of a conversation with Hephaestus, whether a developer may write to it, and
 * the lock that orders an erasure against what a running answer reads. The runtime holds the conversations.
 */
@NamedInterface("conversation")
@NullMarked
package de.tum.cit.aet.hephaestus.mentoring.conversations;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;
