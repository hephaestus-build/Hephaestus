import { useMutation, useQueryClient } from "@tanstack/react-query";

import {
	getMemberOnboardingQueryKey,
	updateGetStartedMutation,
} from "@/api/@tanstack/react-query.gen";
import type { WorkspaceOnboarding } from "@/api/types.gen";
import { problemDetailOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

export function useGetStartedChange(workspaceSlug: string) {
	const queryClient = useQueryClient();
	return {
		...updateGetStartedMutation(),
		// One write at a time, so the answer to the last press is the one that stays.
		scope: { id: `get-started:${workspaceSlug}` },
		onSuccess: async (
			data: WorkspaceOnboarding,
			variables: { path: { workspaceSlug: string } },
		) => {
			const queryKey = getMemberOnboardingQueryKey({ path: variables.path });
			// A read that started before the save would put the old answer back.
			await queryClient.cancelQueries({ queryKey });
			queryClient.setQueryData(queryKey, data);
		},
	};
}

export function useShowGetStarted(workspaceSlug: string) {
	const showing = useMutation({
		...useGetStartedChange(workspaceSlug),
		onError: (error) =>
			toast.error("We could not show Get started", { description: problemDetailOf(error) }),
	});
	return {
		show: () => showing.mutate({ path: { workspaceSlug }, body: { hidden: false } }),
		showing: showing.isPending,
	};
}
