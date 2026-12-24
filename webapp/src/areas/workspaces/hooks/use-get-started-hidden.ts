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
	const updateCache = (data: WorkspaceOnboarding, variables: { path: { workspaceSlug: string } }) =>
		queryClient.setQueryData(getMemberOnboardingQueryKey({ path: variables.path }), data);
	const showing = useMutation({
		...updateGetStartedMutation(),
		onSuccess: updateCache,
		onError: (error) =>
			toast.error("We could not show Get started", { description: problemDetailOf(error) }),
	});
	const show = () => showing.mutate({ path, body: { hidden: false } });
	const hiding = useMutation({
		...updateGetStartedMutation(),
		onSuccess: (data, variables) => {
			updateCache(data, variables);
			toast.info("Get started is hidden. Get started in your account menu shows it again.", {
				action: { label: "Undo", onAction: show },
			});
		},
		onError: (error) =>
			toast.error("We could not hide Get started", { description: problemDetailOf(error) }),
	});
	const hide = () => hiding.mutate({ path, body: { hidden: true } });
	return { hide, show };
}
