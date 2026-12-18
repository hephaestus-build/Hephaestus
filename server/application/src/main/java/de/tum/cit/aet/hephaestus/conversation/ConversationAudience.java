package de.tum.cit.aet.hephaestus.conversation;

/** The direct message bound to a main conversation and inherited by its threads. */
public record ConversationAudience(String teamId, String channelId, String userId) {}
