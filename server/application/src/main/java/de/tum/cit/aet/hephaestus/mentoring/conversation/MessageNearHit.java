package de.tum.cit.aet.hephaestus.mentoring.conversation;

import java.util.UUID;

/** A hit, or a message near it in the same conversation, with the start of its text. */
interface MessageNearHit extends ConversationEntryRepository.SearchHit {
    UUID getHitId();
}
