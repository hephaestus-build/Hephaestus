import type { Tool } from "@/domain/integrations/contract/define-integration";
import { Mark } from "@/integrations/slack/components/Mark";

export const tool = {
	provider: "SLACK",
	name: "Slack",
	mark: Mark,
	order: 2,
	publicHost: "slack.com",
	settings: { slack: { label: "Slack messages", keywords: ["channels"] } },
} satisfies Tool;
