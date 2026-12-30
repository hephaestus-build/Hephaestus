import type { Guidance } from "@/integrations/guidance";
import { adapter } from "./integration";

export const guidance = {
	order: adapter.order,
	connectedWork: `${adapter.name} channels`,
	reviewScope: "Slack threads must be in monitored channels.",
	teamQuestions: "In a Slack direct message, you can ask about your team’s practices.",
	answerContext:
		"In the app, Hephaestus can use new messages in threads you joined in monitored Slack channels.",
	privacy: "You can turn off use of your Slack channel messages.",
	goal: "Slack replies never use your goal.",
} satisfies Guidance;
