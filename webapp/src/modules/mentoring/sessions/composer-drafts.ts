import { readDraft, writeDraft } from "@/lib/drafts";

/** The draft of a workspace's main conversation, which its page and the Hephaestus panel share. */
export function mainConversationDraftKey(workspaceSlug: string): string {
	return `${workspaceSlug}:main`;
}

/**
 * Puts a question into the main conversation's draft, after any words already there, so nothing the
 * developer typed is lost. It sends nothing: the developer reads the draft and sends it.
 */
export function prefillConversationDraft(workspaceSlug: string, text: string) {
	const key = mainConversationDraftKey(workspaceSlug);
	const kept = readDraft(key).trimEnd();
	writeDraft(key, kept === "" ? text : `${kept}\n\n${text}`);
}
