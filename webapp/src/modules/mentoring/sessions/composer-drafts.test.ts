import { expect, it } from "vitest";

import { readDraft, writeDraft } from "@/lib/drafts";

import { mainConversationDraftKey, prefillConversationDraft } from "./composer-drafts";

it("puts a question in an empty draft", () => {
	prefillConversationDraft("acme", "How do I split a pull request?");
	expect(readDraft(mainConversationDraftKey("acme"))).toBe("How do I split a pull request?");
});

it("keeps the words already in the draft, and puts the question after them", () => {
	writeDraft(mainConversationDraftKey("acme"), "About my last review: ");
	prefillConversationDraft("acme", "why was it Not met?");
	expect(readDraft(mainConversationDraftKey("acme"))).toBe(
		"About my last review:\n\nwhy was it Not met?",
	);
	expect(readDraft(mainConversationDraftKey("globex"))).toBe("");
});
