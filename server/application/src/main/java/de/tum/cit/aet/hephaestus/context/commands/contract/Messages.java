package de.tum.cit.aet.hephaestus.context.commands.contract;

/** What a module wants to say outside Hephaestus. Delivery sends it later, and only if {@link MessageOwner} agrees. */
public interface Messages {
    /**
     * Keeps the message in the caller's transaction, and calls no tool. If a message with this key exists, the first one
     * stays as it is.
     */
    void want(Message message);
}
