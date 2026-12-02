import { expect, it } from "vitest";
import { workspacePlace } from "@/lib/conversation-place";
import {
	mainConversationDraftKey,
	prefillConversationDraft,
	readDraft,
	writeDraft,
} from "./composer-drafts";

const ACME = workspacePlace("acme");

it("puts a question in an empty draft", () => {
	prefillConversationDraft(ACME, "How do I split a pull request?");
	expect(readDraft(mainConversationDraftKey(ACME))).toBe("How do I split a pull request?");
});

it("keeps the words already in the draft, and puts the question after them", () => {
	writeDraft(mainConversationDraftKey(ACME), "About my last review: ");
	prefillConversationDraft(ACME, "why was it Not met?");
	expect(readDraft(mainConversationDraftKey(ACME))).toBe(
		"About my last review:\n\nwhy was it Not met?",
	);
	expect(readDraft(mainConversationDraftKey(workspacePlace("globex")))).toBe("");
});
