import type { ConversationTool } from "@/domain/integrations/conversation";
import { tool } from "./tool";

export const conversation = {
	messages: {
		provider: tool.provider,
		deleteMessage:
			"Your message stays in Slack. Hephaestus removes its Slack reply only if it’s less than 24 hours old.",
		deleteConversation:
			"Your Slack messages stay in Slack. Hephaestus removes its Slack replies only if they’re less than 24 hours old.",
		// Slack can refuse to finish a stream after it has already shown part of the answer.
		incomplete: (entry) => entry.kind === "USER" && entry.slackDelivery === "FAILED",
	},
} satisfies ConversationTool;
