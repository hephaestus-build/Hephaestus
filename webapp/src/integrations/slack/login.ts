import type { LoginSettings } from "@/integrations/login";
import { openIdScopes } from "@/integrations/openid-scopes";
import { adapter } from "./integration";

export const login = {
	type: "SLACK",
	name: adapter.name,
	mark: adapter.mark,
	choice: { order: 3, label: "Slack (connect only)" },
	workspaceId: true,
	slackSettings: true,
	scopes: openIdScopes,
	rationale: "Ask Hephaestus questions in Slack.",
} satisfies LoginSettings;
