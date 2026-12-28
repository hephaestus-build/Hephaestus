import { useMutation, useQueryClient } from "@tanstack/react-query";

import {
	getMemberOnboardingQueryKey,
	updateGetStartedMutation,
} from "@/api/@tanstack/react-query.gen";
import type { WorkspaceOnboarding } from "@/api/types.gen";
import { problemDetailOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

/**
 * Hides Get started on the reader's pages in this workspace, on each of their devices, and shows it
 * again. The member onboarding read says which one holds.
 */
export function useGetStartedHidden(workspaceSlug: string) {
	const queryClient = useQueryClient();
	const path = { workspaceSlug };
	const updateCache = async (
		data: WorkspaceOnboarding,
		variables: { path: { workspaceSlug: string } },
	) => {
		const queryKey = getMemberOnboardingQueryKey({ path: variables.path });
		// A read that started before the save would put the old answer back.
		await queryClient.cancelQueries({ queryKey });
		queryClient.setQueryData(queryKey, data);
	};
	// One write at a time, so the answer to the last press is the one that stays.
	const scope = { id: `get-started:${workspaceSlug}` };
	const showing = useMutation({
		...updateGetStartedMutation(),
		scope,
		onSuccess: updateCache,
		onError: (error) =>
			toast.error("We could not show Get started", { description: problemDetailOf(error) }),
	});
	const show = () => showing.mutate({ path, body: { hidden: false } });
	const hiding = useMutation({
		...updateGetStartedMutation(),
		scope,
		onSuccess: async (data, variables) => {
			await updateCache(data, variables);
			toast.info("Get started is hidden. Get started in your account menu shows it again.", {
				action: { label: "Undo", onAction: show },
			});
		},
		onError: (error) =>
			toast.error("We could not hide Get started", { description: problemDetailOf(error) }),
	});
	const hide = () => hiding.mutate({ path, body: { hidden: true } });
	return { hide, show, showing: showing.isPending };
}
