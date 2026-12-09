import type { WorkspaceOnboarding } from "@tumaet/hephaestus-sdk/generated/types.gen";

export function workspaceOnboarding(workspaceName = "Acme"): WorkspaceOnboarding {
	return {
		workspaceName,
		enabled: false,
		needsSetup: false,
		aiChoiceRequired: false,
		links: [],
		aiOptions: [],
	};
}
