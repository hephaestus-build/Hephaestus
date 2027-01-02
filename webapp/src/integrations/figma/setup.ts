import type { Setup } from "@/domain/integrations/setup";
import { scopeText, selectionScope } from "./selection";
import { tool } from "./tool";

export const setup = {
	source: tool,
	scopeInput: { parse: selectionScope, format: scopeText },
	sharedConversation:
		"Hephaestus comments and answers in the files of this connection. Everybody who can open the file can read that.",
	reviewChange: "design",

	scope: { one: "file", many: "files" },
	add: { label: "Connect", rest: tool.name },
	offers: "Designs and boards in Work, and reviews of the files you choose.",
	select: () => "Include a Figma file, a FigJam board or a folder.",
	credentials: {
		credential: "token",
		replace: "Reconnect Figma with the same account.",
		webhookAccess: "Give the Figma app permission to read and manage webhooks.",
	},
	disconnect: () => ({
		name: tool.name,
		stops: "Hephaestus stops reading files and posting comments in Figma.",
		again: "Choose the files and folders again when you reconnect.",
		answerSource: "these files",
		content: "files and comments in Figma",
		results: "these designs",
		quote: "a comment",
	}),
} satisfies Setup;
