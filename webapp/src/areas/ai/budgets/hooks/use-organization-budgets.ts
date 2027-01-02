import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useRef, useState } from "react";
import {
	getOrganizationLlmBudgetOptions,
	getOrganizationLlmUsageReportQueryKey,
	getOrganizationWorkspaceLlmUsageReportQueryKey,
	getPersonalAiReadinessQueryKey,
	resetOrganizationLlmBudgetMutation,
	updateOrganizationLlmBudgetMutation,
	updateWorkspaceSharedLlmBudgetMutation,
} from "@/api/@tanstack/react-query.gen";
import type { AdminWorkspaceLlmUsage } from "@/api/types.gen";
import { panelState } from "@/lib/panel-state";
import { problemDetailOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

export function useOrganizationBudgets() {
	const queryClient = useQueryClient();
	const [editing, setEditing] = useState<AdminWorkspaceLlmUsage | null>(null);
	const onScreenWorkspaceRef = useRef<AdminWorkspaceLlmUsage | null>(null);
	const editBudgetFor = (workspace: AdminWorkspaceLlmUsage | null) => {
		onScreenWorkspaceRef.current = workspace;
		setEditing(workspace);
	};
	const updateBudget = useMutation({
		...updateWorkspaceSharedLlmBudgetMutation(),
		onSuccess: (_data, variables) => {
			void queryClient.invalidateQueries({ queryKey: getOrganizationLlmUsageReportQueryKey() });
			void queryClient.invalidateQueries({
				queryKey: getOrganizationWorkspaceLlmUsageReportQueryKey({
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

	const handleSubmitBudget = (monthlyBudgetUsd: number | null) => {
		if (!editing) {
			return;
		}
		updateBudget.mutate({
			path: { workspaceSlug: editing.workspaceSlug },
			body: monthlyBudgetUsd == null ? { unlimited: true } : { monthlyBudgetUsd },
		});
	};

	const limitOptions = getOrganizationLlmBudgetOptions();
	const limitQuery = useQuery(limitOptions);
	const [editingLimit, setEditingLimit] = useState(false);
	const limitSaved = async () => {
		setEditingLimit(false);
		await Promise.all([
			queryClient.invalidateQueries({ queryKey: limitOptions.queryKey }),
			queryClient.invalidateQueries({ queryKey: getPersonalAiReadinessQueryKey() }),
		]);
		toast.success("Organization limit updated");
	};
	const setLimit = useMutation({ ...updateOrganizationLlmBudgetMutation(), onSuccess: limitSaved });
	const removeLimit = useMutation({
		...resetOrganizationLlmBudgetMutation(),
		onSuccess: limitSaved,
	});
	const limitError = setLimit.error ?? removeLimit.error;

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
		organizationBudget: {
			state: panelState(limitQuery, (budget) => ({ status: "ready" as const, budget })),
			editing: editingLimit,
			pending: setLimit.isPending || removeLimit.isPending,
			serverError: limitError
				? problemDetailOf(limitError, "We could not save the limit")
				: undefined,
			onEdit: (open: boolean) => {
				setEditingLimit(open);
				setLimit.reset();
				removeLimit.reset();
			},
			onSubmit: (monthlyBudgetUsd: number | null) => {
				if (monthlyBudgetUsd == null) {
					setLimit.reset();
					removeLimit.mutate({});
				} else {
					removeLimit.reset();
					setLimit.mutate({ body: { monthlyBudgetUsd } });
				}
			},
		},
	};
}
