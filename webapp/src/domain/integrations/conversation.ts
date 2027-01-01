import type { ConversationEntry } from "@/api/types.gen";
import { providerGrammar } from "@/domain/items/grammar";

export interface ConversationTool {
	messages: {
		provider: string;
		deleteMessage: string;
		deleteConversation: string;
		incomplete: (entry: ConversationEntry) => boolean;
	};
}

const tools = Object.values(
	import.meta.glob<ConversationTool>("../../integrations/*/conversation-source.ts", {
		eager: true,
		import: "conversation",
	}),
);
const grammar = providerGrammar({ kinds: [] });
const surfaces = tools.map(({ messages }) => ({
	...messages,
	source: grammar.source(messages),
}));

/** A whole conversation can include messages from a tool that has since been disconnected. */
export const conversationDeletion = surfaces
	.map(({ deleteConversation }) => deleteConversation)
	.join(" ");

/** The tool whose direct message holds this. One tool has a direct message with Hephaestus, so the surface names none. */
export function conversationSource(surface: ConversationEntry["surface"]) {
	return surface === "TOOL" ? surfaces[0] : undefined;
}

export function incompleteDelivery(entry: ConversationEntry) {
	return surfaces.find(({ incomplete }) => incomplete(entry))?.source.name;
}
