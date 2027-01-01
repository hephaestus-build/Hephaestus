package de.tum.cit.aet.hephaestus.context.commands.contract;

/** The module that wants a message decides whether it may still go. */
public interface MessageOwner {
    /**
     * May a message start to go to this place now? Delivery asks in the transaction that records the start, before it
     * locks anything of its own. False ends the message. Delivery asks again before each further write.
     */
    boolean mayGo(long workspaceId, Message.Place place);
}
