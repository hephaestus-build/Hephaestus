/** The path of a conversation with Hephaestus. Without a room it is the main conversation of the person. */
export const conversationPath = (workspaceSlug: string, room?: string) => ({
	workspaceSlug,
	conversationId: room ?? "main",
});
