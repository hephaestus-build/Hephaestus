import type { LoginSettings } from "@/domain/accounts/login";
import { openIdScopes } from "@/domain/integrations/openid-scopes";
import { tool } from "./tool";

export const login = {
	type: "SLACK",
	name: tool.name,
	mark: tool.mark,
	choice: { order: 3, label: "Slack (connect only)" },
	workspaceId: true,
	setup:
		"Use the same Slack app client ID and secret. Add this redirect URI to the app’s redirect URLs.",
	slackSettings: true,
	scopes: openIdScopes,
	rationale: "Ask Hephaestus questions in Slack.",
} satisfies LoginSettings;
