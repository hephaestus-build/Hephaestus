package de.tum.cit.aet.hephaestus.context.commands.contract;

/**
 * A text that a module wants on a tool.
 *
 * @param key names the message for good, over all workspaces: Delivery never posts a second message for it
 * @param text plain text; Delivery makes the words of the tool from it and adds its own marker
 */
public record Message(String key, long workspaceId, Place place, String text) {
    /**
     * Where the message goes.
     *
     * @param tool the tool, by the name that Accounts gives to it
     * @param itemId the work that the message is on
     * @param address the place on the work, as the tool names it
     * @param repliesTo the comment of the tool that the message answers; without this comment nothing is posted
     */
    public record Place(String tool, long connectionId, long itemId, String address, String repliesTo) {}
}
