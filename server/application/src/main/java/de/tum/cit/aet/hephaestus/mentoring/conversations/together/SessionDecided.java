package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import org.jspecify.annotations.Nullable;

/**
 * A session has read the news of an item and decided what it says, also that it says nothing. It is told in the
 * transaction that saves the reading or the end of a text.
 *
 * @param person the person of a personal session; null for the shared session
 */
public record SessionDecided(
        long workspaceId,
        long itemId,
        String session,
        @Nullable Long person) {}
