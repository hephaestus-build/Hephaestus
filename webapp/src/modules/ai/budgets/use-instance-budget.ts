import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import {
	adminClearInstallationLlmBudgetMutation,
	adminGetLlmUsageReportQueryKey,
	adminUpdateInstallationLlmBudgetMutation,
	getPersonalAiReadinessQueryKey,
} from "@/api/@tanstack/react-query.gen";
import { problemDetailOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

export function useInstanceBudget() {
	const queryClient = useQueryClient();
	const [editingInstallation, setEditingInstallation] = useState(false);
	const installationSaved = async () => {
		setEditingInstallation(false);
		await Promise.all([
			queryClient.invalidateQueries({ queryKey: adminGetLlmUsageReportQueryKey() }),
			queryClient.invalidateQueries({ queryKey: getPersonalAiReadinessQueryKey() }),
		]);
		toast.success("Installation budget updated");
	};
	const setInstallation = useMutation({
		...adminUpdateInstallationLlmBudgetMutation(),
		onSuccess: installationSaved,
	});
	const clearInstallation = useMutation({
		...adminClearInstallationLlmBudgetMutation(),
		onSuccess: installationSaved,
		onError: (error) =>
			toast.error("We could not clear the budget", { description: problemDetailOf(error) }),
	});

	return {
		editing: editingInstallation,
		pending: setInstallation.isPending || clearInstallation.isPending,
		serverError: setInstallation.error
			? problemDetailOf(setInstallation.error, "We could not save the budget")
			: undefined,
		onClear: () => clearInstallation.mutate({}),
		onEdit: (open: boolean) => {
			setEditingInstallation(open);
			if (!open) {
				setInstallation.reset();
			}
		},
		onSubmit: (monthlyBudgetUsd: number | null) =>
			setInstallation.mutate({
				body: monthlyBudgetUsd == null ? { unlimited: true } : { monthlyBudgetUsd },
			}),
	};
}
