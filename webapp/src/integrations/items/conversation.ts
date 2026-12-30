import type { ConversationEntry } from "@/api/types.gen";
import { providerGrammar } from "./grammar";

export interface ConversationTool {
	documents: Record<string, string>;
	messages?: {
		provider: string;
		deleteMessage: string;
		deleteConversation: string;
		incomplete: (entry: ConversationEntry) => boolean;
	};
}

const tools = Object.values(
	import.meta.glob<ConversationTool>("/src/integrations/*/conversation-source.ts", {
		eager: true,
		import: "conversation",
	}),
);
const grammar = providerGrammar({ kinds: [] });
const surfaces = tools.flatMap(({ messages }) =>
	messages ? [{ ...messages, source: grammar.source(messages) }] : [],
);

/** A whole conversation can include messages from a tool that has since been disconnected. */
export const conversationDeletion = surfaces
	.map(({ deleteConversation }) => deleteConversation)
	.join(" ");

/** A message surface identifies the tool, never a particular connection or channel. */
export function conversationSource(surface: ConversationEntry["surface"]) {
	return surfaces.find(({ provider }) => provider === surface);
}

export const conversationDocuments = Object.fromEntries(
	tools.flatMap(({ documents }) => Object.entries(documents)),
);

export function incompleteDelivery(entry: ConversationEntry) {
	return surfaces.find(({ incomplete }) => incomplete(entry))?.source.name;
}
