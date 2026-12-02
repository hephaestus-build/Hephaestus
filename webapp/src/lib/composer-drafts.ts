/**
 * Unsent text per composer, for this tab: switching to another thread and back restores what the
 * developer was writing there. Memory only; a reload starts empty.
 */
const drafts = new Map<string, string>();

export function readDraft(key: string): string {
	return drafts.get(key) ?? "";
}

export function writeDraft(key: string, text: string) {
	if (text === "") {
		drafts.delete(key);
	} else {
		drafts.set(key, text);
	}
}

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

/** Forgets every draft, as a test that starts a new tab needs. */
export function clearDrafts() {
	drafts.clear();
}
