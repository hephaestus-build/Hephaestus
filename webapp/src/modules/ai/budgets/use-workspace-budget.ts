import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useRef, useState } from "react";
import {
	getLlmUsageReportQueryKey,
	updateWorkspaceLlmBudgetMutation,
} from "@/api/@tanstack/react-query.gen";
import { problemDetailOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

export function useWorkspaceBudget(workspaceSlug: string) {
	const queryClient = useQueryClient();
	const [isEditingOwnProviderCap, setIsEditingOwnProviderCap] = useState(false);
	const isCapDialogOnScreenRef = useRef(false);
	const editOwnProviderCap = (isEditing: boolean) => {
		isCapDialogOnScreenRef.current = isEditing;
		setIsEditingOwnProviderCap(isEditing);
	};

	const updateOwnProviderCap = useMutation({
		...updateWorkspaceLlmBudgetMutation(),
		onSuccess: (_data, variables) => {
			void queryClient.invalidateQueries({
				queryKey: getLlmUsageReportQueryKey({ path: { workspaceSlug } }),
			});
			toast.success(
				variables.body.unlimited === true
					? "No limit saved. New calls resume within a minute."
					: "Cap saved. New calls resume within a minute.",
			);
			editOwnProviderCap(false);
		},
		onError: (saveError) => {
			if (!isCapDialogOnScreenRef.current) {
				toast.error("We could not save the cap", { description: problemDetailOf(saveError) });
			}
		},
	});

	return {
		onEditOwnProviderCap: () => editOwnProviderCap(true),
		dialog: {
			open: isEditingOwnProviderCap,
			pending: updateOwnProviderCap.isPending,
			serverError:
				updateOwnProviderCap.error == null
					? null
					: problemDetailOf(updateOwnProviderCap.error, "We could not save the cap"),
			onOpenChange: (open: boolean) => {
				if (!open) {
					editOwnProviderCap(false);
					updateOwnProviderCap.reset();
				}
			},
			onSubmit: (monthlyBudgetUsd: number | null) =>
				updateOwnProviderCap.mutate({
					path: { workspaceSlug },
					body: monthlyBudgetUsd == null ? { unlimited: true } : { monthlyBudgetUsd },
				}),
		},
	};
}
