import type { ConversationEntry } from "@/api/types.gen";
import { providerGrammar } from "./grammar";

const slack = {
	source: providerGrammar({ kinds: [] }).source({ provider: "SLACK" }),
	deleteMessage:
		"Your message stays in Slack. Hephaestus removes its Slack reply only if it’s less than 24 hours old.",
};

/** A whole conversation can include messages from a tool that has since been disconnected. */
export const conversationDeletion =
	"Your Slack messages stay in Slack. Hephaestus removes its Slack replies only if they’re less than 24 hours old.";

/** A message surface identifies the tool, never a particular connection or channel. */
export function conversationSource(surface: ConversationEntry["surface"]) {
	return surface === "SLACK" ? slack : undefined;
}

export const conversationDocuments = {
	SLACK_CONVERSATIONS: `${slack.source.name} threads you took part in`,
	OUTLINE_DOCS: "Team documentation",
};

/** Slack can refuse to finish a stream after it has already shown part of the answer. */
export function incompleteDelivery(entry: ConversationEntry) {
	return entry.kind === "USER" && entry.slackDelivery === "FAILED" ? slack.source.name : undefined;
}
