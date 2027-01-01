import type { Guidance } from "@/domain/integrations/guidance";
import { tool } from "./tool";

export const guidance = {
	order: tool.order,
	connectedWork: `${tool.name} channels`,
	reviewScope: "Slack threads must be in monitored channels.",
	teamQuestions: "In a Slack direct message, you can ask about your team’s practices.",
	answerContext:
		"In the app, Hephaestus can use new messages in threads you joined in monitored Slack channels.",
	privacy: "You can turn off use of your Slack channel messages.",
	goal: "Slack replies never use your goal.",
} satisfies Guidance;
