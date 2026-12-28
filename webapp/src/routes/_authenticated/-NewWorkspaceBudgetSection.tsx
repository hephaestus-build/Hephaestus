import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";

import {
	adminClearNewWorkspaceLlmBudgetMutation,
	adminGetNewWorkspaceLlmBudgetOptions,
	adminGetNewWorkspaceLlmBudgetQueryKey,
	adminUpdateNewWorkspaceLlmBudgetMutation,
} from "@/api/@tanstack/react-query.gen";
import type { NewWorkspaceBudget } from "@/api/types.gen";
import {
	InstanceNewWorkspaceBudgetCard,
	type NewWorkspaceBudgetState,
} from "@/areas/ai-models/admin/instance-llm/InstanceNewWorkspaceBudgetCard";
import { InstanceNewWorkspaceBudgetDialog } from "@/areas/ai-models/admin/instance-llm/InstanceNewWorkspaceBudgetDialog";
import { readRetry } from "@/lib/panel-state";
import { problemDetailOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

export function NewWorkspaceBudgetSection() {
	const queryClient = useQueryClient();
	const budgetQuery = useQuery(adminGetNewWorkspaceLlmBudgetOptions());
	const [editing, setEditing] = useState<NewWorkspaceBudget | null>(null);
	const show = async (saved: NewWorkspaceBudget) => {
		// A read that started before the write ended can hold the old default: it must not land after it.
		await queryClient.cancelQueries({ queryKey: adminGetNewWorkspaceLlmBudgetQueryKey() });
		queryClient.setQueryData(adminGetNewWorkspaceLlmBudgetQueryKey(), saved);
	};
	const choose = useMutation({
		...adminUpdateNewWorkspaceLlmBudgetMutation(),
		onSuccess: async (saved) => {
			await show(saved);
			setEditing(null);
			toast.success("Default saved. It applies to workspaces created from now on.");
		},
	});
	const clear = useMutation({
		...adminClearNewWorkspaceLlmBudgetMutation(),
		onSuccess: async (saved) => {
			await show(saved);
			toast.success("Default cleared. New workspaces start without a budget.");
		},
		onError: (error) =>
			toast.error("We could not clear the default", { description: problemDetailOf(error) }),
	});

	let state: NewWorkspaceBudgetState = { status: "loading" };
	const budget = budgetQuery.data;
	if (budget) {
		state = {
			status: "ready",
			budget,
			clearing: clear.isPending,
			onChoose: () => setEditing(budget),
			onClear: () => clear.mutate({}),
		};
	} else if (budgetQuery.isError) {
		state = { status: "error", error: budgetQuery.error, ...readRetry(budgetQuery) };
	}

	return (
		<>
			<InstanceNewWorkspaceBudgetCard state={state} />
			<InstanceNewWorkspaceBudgetDialog
				budget={editing}
				pending={choose.isPending}
				serverError={
					choose.error == null
						? null
						: problemDetailOf(choose.error, "We could not save the default")
				}
				onOpenChange={(open) => {
					if (!open) {
						setEditing(null);
						choose.reset();
					}
				}}
				onSubmit={(monthlyBudgetUsd) =>
					choose.mutate({
						body: monthlyBudgetUsd == null ? { unlimited: true } : { monthlyBudgetUsd },
					})
				}
			/>
		</>
	);
}
