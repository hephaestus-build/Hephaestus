import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useRef, useState } from "react";
import {
	adminClearInstallationLlmBudgetMutation,
	adminUpdateInstallationLlmBudgetMutation,
	getPersonalAiReadinessQueryKey,
	adminGetLlmUsageReportQueryKey,
	adminUpdateWorkspaceLlmBudgetMutation,
	getLlmUsageReportQueryKey,
} from "@/api/@tanstack/react-query.gen";
import type { AdminWorkspaceLlmUsage } from "@/api/types.gen";
import { problemDetailOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

export function useInstanceBudgets() {
	const queryClient = useQueryClient();
	const [editing, setEditing] = useState<AdminWorkspaceLlmUsage | null>(null);
	const onScreenWorkspaceRef = useRef<AdminWorkspaceLlmUsage | null>(null);
	const editBudgetFor = (workspace: AdminWorkspaceLlmUsage | null) => {
		onScreenWorkspaceRef.current = workspace;
		setEditing(workspace);
	};
	const updateBudget = useMutation({
		...adminUpdateWorkspaceLlmBudgetMutation(),
		onSuccess: (_data, variables) => {
			void queryClient.invalidateQueries({ queryKey: adminGetLlmUsageReportQueryKey() });
			void queryClient.invalidateQueries({
				queryKey: getLlmUsageReportQueryKey({
					path: { workspaceSlug: variables.path.workspaceSlug },
				}),
			});
			toast.success(
				variables.body.unlimited === true
					? "No limit saved. New calls resume within a minute."
					: "Budget saved. New calls resume within a minute.",
			);
			editBudgetFor(null);
		},
		onError: (error, variables) => {
			if (onScreenWorkspaceRef.current?.workspaceSlug !== variables.path.workspaceSlug) {
				toast.error("We could not save the budget", { description: problemDetailOf(error) });
			}
		},
	});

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

	const handleSubmitBudget = (monthlyBudgetUsd: number | null) => {
		if (!editing) {
			return;
		}
		updateBudget.mutate({
			path: { workspaceSlug: editing.workspaceSlug },
			body: monthlyBudgetUsd == null ? { unlimited: true } : { monthlyBudgetUsd },
		});
	};

	return {
		editBudgetFor,
		workspaceBudget: {
			workspace: editing,
			pending: updateBudget.isPending,
			serverError:
				updateBudget.error == null
					? null
					: problemDetailOf(updateBudget.error, "We could not save the budget"),
			onOpenChange: (open: boolean) => {
				if (!open) {
					editBudgetFor(null);
					updateBudget.reset();
				}
			},
			onSubmit: handleSubmitBudget,
		},
		installationBudget: {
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
		},
	};
}
