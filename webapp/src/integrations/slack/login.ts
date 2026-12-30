import type { LoginSettings } from "@/integrations/login";
import { openIdScopes } from "@/integrations/openid-scopes";
import { tool } from "./tool";

export const login = {
	type: "SLACK",
	name: tool.name,
	mark: tool.mark,
	choice: { order: 3, label: "Slack (connect only)" },
	workspaceId: true,
	slackSettings: true,
	scopes: openIdScopes,
	rationale: "Ask Hephaestus questions in Slack.",
} satisfies LoginSettings;
