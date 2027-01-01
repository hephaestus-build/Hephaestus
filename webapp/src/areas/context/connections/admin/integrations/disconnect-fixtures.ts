import type { DisconnectEffects } from "@/api/types.gen";
import type { DisconnectTool } from "@/areas/context/connections/lib/settings";
import { exampleReference } from "@/stories/integrations/test-data";

export function exampleDisconnectTarget(provider: string, title: string) {
	return {
		connectionId: 7,
		etag: '"3"',
		reference: exampleReference({ kind: "tool", id: "7", provider, title }),
	};
}
const SCM_EFFECTS = {
	erased: ["WORK", "REPOSITORIES", "TEAMS", "ACTIVITY", "PRACTICE_CHECKS", "FEEDBACK", "ANSWERS"],
	kept: [
		"PROVIDER_CONTENT",
		"WORKSPACE",
		"CONVERSATIONS",
		"OTHER_CHECKS",
		"REVIEW_RECORDS",
		"CONNECTION_HISTORY",
		"SHARED_WORK",
	],
};

/** What each tool's adapter declares on the server. */
export const DISCONNECT_EFFECTS: Readonly<Record<DisconnectTool, DisconnectEffects>> = {
	GITHUB_APP: { ...SCM_EFFECTS, atProvider: [] },
	GITHUB_TOKEN: { ...SCM_EFFECTS, atProvider: ["REVOKE_ACCESS_TOKEN"] },
	GITLAB: { ...SCM_EFFECTS, atProvider: ["REVOKE_ACCESS_TOKEN"] },
	SLACK: {
		erased: [
			"MESSAGES",
			"CHANNELS",
			"DIRECT_MESSAGES",
			"CONTEXT_PERMISSIONS",
			"PRACTICE_CHECKS",
			"FEEDBACK",
			"ANSWERS",
		],
		kept: [
			"PROVIDER_CONTENT",
			"WORKSPACE",
			"CONVERSATIONS",
			"MESSAGE_CHOICES",
			"CHANNEL_HISTORY",
			"OTHER_CHECKS",
			"REVIEW_RECORDS",
			"CONNECTION_HISTORY",
		],
		atProvider: ["REMOVE_APP"],
	},
	FIGMA: {
		erased: ["WORK", "CONTEXT_PERMISSIONS", "PRACTICE_CHECKS", "FEEDBACK", "ANSWERS"],
		kept: [
			"PROVIDER_CONTENT",
			"WORKSPACE",
			"CONVERSATIONS",
			"OTHER_CHECKS",
			"REVIEW_RECORDS",
			"CONNECTION_HISTORY",
		],
		atProvider: ["REMOVE_APP"],
	},
	OUTLINE: {
		erased: ["DOCUMENTS", "COLLECTIONS", "PRACTICE_CHECKS", "FEEDBACK", "ANSWERS"],
		kept: [
			"PROVIDER_CONTENT",
			"WORKSPACE",
			"CONVERSATIONS",
			"OTHER_CHECKS",
			"REVIEW_RECORDS",
			"CONNECTION_HISTORY",
		],
		atProvider: ["REVOKE_API_KEY"],
	},
};
