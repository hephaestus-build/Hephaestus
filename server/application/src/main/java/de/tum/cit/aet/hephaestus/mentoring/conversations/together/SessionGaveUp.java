package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import org.jspecify.annotations.Nullable;

/**
 * A session could not finish with the news of an item and does not try again by itself. It is told in the transaction
 * that records it. Something new can still start the session, and then it finds the news.
 *
 * @param person the person of a personal session; null for the shared session
 */
public record SessionGaveUp(
        long workspaceId, long itemId, @Nullable Long person) {}
