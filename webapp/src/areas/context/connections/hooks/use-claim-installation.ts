import { useMutation } from "@tanstack/react-query";

import { claimGitHubInstallationMutation } from "@/api/@tanstack/react-query.gen";

export function useClaimInstallation(openWorkspace: (workspaceSlug: string) => void) {
	return useMutation({
		...claimGitHubInstallationMutation(),
		onSuccess: ({ workspaceSlug }) => openWorkspace(workspaceSlug),
	});
}
