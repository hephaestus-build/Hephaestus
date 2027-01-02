import { useMutation } from "@tanstack/react-query";

import { createWorkspaceMutation, getInstanceToolsOptions } from "@/api/@tanstack/react-query.gen";
import { problemDetailOf, stepUpChallengeOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

export const availableTools = () => getInstanceToolsOptions();

export const instanceToolsOptions = () => ({
	...availableTools(),
	staleTime: 5 * 60 * 1000,
});

export function useCreateWorkspace(open: (workspaceSlug: string) => Promise<void>) {
	return useMutation({
		...createWorkspaceMutation(),
		onSuccess: async ({ workspaceSlug }) => open(workspaceSlug),
		onError: (error) => {
			if (!stepUpChallengeOf(error)) {
				toast.error(problemDetailOf(error, "Couldn’t create the workspace. Try again."));
			}
		},
	});
}
