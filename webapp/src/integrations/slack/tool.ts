import type { Tool } from "@/integrations/define-integration";
import { Mark } from "@/integrations/slack/components/Mark";

export const tool = {
	provider: "SLACK",
	name: "Slack",
	mark: Mark,
	order: 2,
	publicHost: "slack.com",
} satisfies Tool;
