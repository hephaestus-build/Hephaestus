import { useMutation } from "@tanstack/react-query";

import { problemDetailOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

import { useGetStartedChange, useShowGetStarted } from "./use-show-get-started";

/** Hides Get started on the reader's pages in this workspace, on each of their devices. */
export function useGetStartedHidden(workspaceSlug: string) {
	const { show, showing } = useShowGetStarted(workspaceSlug);
	const change = useGetStartedChange(workspaceSlug);
	const hiding = useMutation({
		...change,
		onSuccess: async (data, variables) => {
			await change.onSuccess(data, variables);
			toast.info("Get started is hidden. Get started in your account menu shows it again.", {
				action: { label: "Undo", onAction: show },
			});
		},
		onError: (error) =>
			toast.error("We could not hide Get started", { description: problemDetailOf(error) }),
	});
	const hide = () => hiding.mutate({ path: { workspaceSlug }, body: { hidden: true } });
	return { hide, show, showing };
}
