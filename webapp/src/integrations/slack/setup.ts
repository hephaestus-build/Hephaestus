import type { Setup } from "@/domain/integrations/setup";
import { TOKEN } from "@/domain/integrations/setup-words";
import { article } from "@/domain/items/work-nouns";
import { tool } from "./tool";

export const setup = {
	source: tool,
	sharedConversation:
		"Hephaestus answers in the channels of this connection. Everybody in the channel can read that.",
	connectionFailures: [
		[
			"app_refused",
			"Slack refused the connection. Start it again. If Slack refuses it again, ask your instance operator to check the Slack app settings.",
		],
		[
			"token_rotation_on",
			"The Slack app uses token rotation, which Hephaestus does not support. Ask your instance operator to turn it off in the Slack app settings.",
		],
	],

	scope: { one: "channel", many: "channels" },
	add: { label: "Connect", rest: tool.name },
	offers:
		"Conversations with Hephaestus in direct messages, and answers in the channels you choose.",
	select: (noun, name) => `Choose ${article(noun)} to monitor in ${name}.`,
	credentials: {
		...TOKEN,
		refused: {
			title: "Slack did not confirm this token",
			happened:
				"Until Slack accepts a token, Hephaestus does not use the Slack data of this workspace.",
			repair:
				"If someone removed the app in Slack, disconnect Slack. If not, allow the IP address of the Hephaestus server in the settings of the Slack app, or reconnect Slack.",
		},
	},
	deletion: {
		keeps: "the Slack app installation",
		revokes: "Hephaestus revokes the Slack bot token only when no other workspace uses it.",
	},
	disconnect: () => ({
		name: tool.name,
		erasesAllPotentialAnswers: true,
		stops: "Hephaestus stops reading and answering in Slack.",
		again:
			"Add and activate each channel again. Erased Checks, Findings and feedback do not come back.",
		instead: "To replace only the token, cancel and select Reconnect Slack.",
		answerSource: "these messages",
		content: "messages in Slack",
		results: "these threads",
		quote: "a message",
	}),
} satisfies Setup;
