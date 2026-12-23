import type { DisconnectEffects } from "@/api/types.gen";
import type { DisconnectTool } from "./disconnect-words";

const SCM_EFFECTS = {
	erased: ["WORK", "REPOSITORIES", "TEAMS", "ACTIVITY", "PRACTICE_RESULTS", "FEEDBACK", "ANSWERS"],
	kept: [
		"PROVIDER_CONTENT",
		"WORKSPACE",
		"CONVERSATIONS",
		"OTHER_RESULTS",
		"REVIEW_RECORDS",
		"CONNECTION_HISTORY",
		"SHARED_WORK",
	],
};

export const GITHUB_TOKEN_EFFECTS: DisconnectEffects = {
	...SCM_EFFECTS,
	atProvider: ["REVOKE_ACCESS_TOKEN"],
};

/** What each tool's adapter declares on the server. GitHub is connected through its App. */
export const DISCONNECT_EFFECTS: Readonly<Record<DisconnectTool, DisconnectEffects>> = {
	GITHUB: { ...SCM_EFFECTS, atProvider: [] },
	GITLAB: { ...SCM_EFFECTS, atProvider: ["REVOKE_ACCESS_TOKEN"] },
	SLACK: {
		erased: [
			"MESSAGES",
			"CHANNELS",
			"DIRECT_MESSAGES",
			"CONTEXT_PERMISSIONS",
			"PRACTICE_RESULTS",
			"FEEDBACK",
			"ANSWERS",
		],
		kept: [
			"PROVIDER_CONTENT",
			"WORKSPACE",
			"CONVERSATIONS",
			"MESSAGE_CHOICES",
			"CHANNEL_HISTORY",
			"OTHER_RESULTS",
			"REVIEW_RECORDS",
			"CONNECTION_HISTORY",
		],
		atProvider: ["REMOVE_APP"],
	},
	OUTLINE: {
		erased: ["DOCUMENTS", "COLLECTIONS", "PRACTICE_RESULTS", "FEEDBACK", "ANSWERS"],
		kept: [
			"PROVIDER_CONTENT",
			"WORKSPACE",
			"CONVERSATIONS",
			"OTHER_RESULTS",
			"REVIEW_RECORDS",
			"CONNECTION_HISTORY",
		],
		atProvider: ["REVOKE_API_KEY"],
	},
};
