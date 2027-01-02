import { lazy } from "react";
import type { Setup } from "@/domain/integrations/setup";
import { article } from "@/domain/items/work-nouns";
import { tool } from "./tool";

export const setup = {
	source: tool,
	scopeIcon: lazy(async () => {
		const { OutlineCollectionIcon } = await import("./items/document/CollectionIcon");
		return { default: OutlineCollectionIcon };
	}),
	sharedConversation:
		"Hephaestus comments and answers in the collections of this connection. Everybody who can read the document can read that.",
	reviewChange: "document",

	scope: { one: "collection", many: "collections" },
	add: { label: "Connect", rest: tool.name },
	offers:
		"Answers that use your documents, and reviews of the documents in the collections you choose.",
	select: (noun, name) => `Select ${article(noun)} to sync from ${name}.`,
	credentials: {
		credential: "API key",
		replace: "Enter a new key under API key.",
		webhookAccess:
			"Check that the owner of the API key can manage webhooks in Outline. If they can, ask your instance operator to check the server log.",
	},
	deletion: {
		keeps: "Outline API keys",
	},
	disconnect: () => ({
		name: tool.name,
		stops: "Hephaestus stops syncing Outline.",
		again:
			"Add each collection again to mirror its documents. Erased Checks, Findings and feedback do not come back.",
		instead: "To use a new API key, cancel and select Replace key.",
		answerSource: "these documents",
		content: "documents in Outline",
		results: "these documents",
		quote: "a document",
	}),
} satisfies Setup;
