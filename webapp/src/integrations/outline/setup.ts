import { article } from "@/integrations/items/phrasing";
import type { Setup } from "@/integrations/setup";
import { tool } from "./tool";

export const setup = {
	source: tool,
	scope: { one: "collection", many: "collections" },
	add: { label: "Connect", rest: tool.name },
	select: (noun, name) => `Select ${article(noun)} to sync from ${name}.`,
	credentials: {
		credential: "API key",
		replace: "Enter a new key under Replace API key.",
		webhookAccess:
			"Check that the owner of the API key can manage webhooks in Outline. If they can, ask your instance operator to check the server log.",
	},
	disconnect: {
		OUTLINE: {
			name: tool.name,
			stops: "Hephaestus stops syncing Outline.",
			again:
				"Add each collection again to mirror its documents. Erased results and feedback do not come back.",
			instead: "To use a new API key, cancel and use Replace API key.",
			answerSource: "these documents",
			content: "documents in Outline",
			results: "these documents",
			quote: "a document",
		},
	},
} satisfies Setup;
