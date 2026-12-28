import type { NewWorkspaceBudget } from "@/api/types.gen";
import { BudgetAmountDialog } from "@/areas/ai-models/admin/usage/BudgetAmountDialog";

export interface InstanceNewWorkspaceBudgetDialogProps {
	/** `null` keeps the dialog closed. */
	budget: NewWorkspaceBudget | null;
	pending: boolean;
	serverError?: string | null;
	onOpenChange: (open: boolean) => void;
	/** `null` chooses "No limit". */
	onSubmit: (monthlyBudgetUsd: number | null) => void;
}

/** Chooses the shared-model budget that each new workspace starts with: an amount, or No limit. */
export function InstanceNewWorkspaceBudgetDialog({
	budget,
	pending,
	serverError,
	onOpenChange,
	onSubmit,
}: InstanceNewWorkspaceBudgetDialogProps) {
	return (
		<BudgetAmountDialog
			open={budget !== null}
			title="Set budget for new workspaces"
			description="Set the monthly shared-model budget for workspaces created after you save. Enter $0 to prevent paid shared-model calls in new workspaces."
			fieldLabel="Monthly budget (USD)"
			submitLabel="Save default"
			currentValueUsd={budget?.monthlyBudgetUsd ?? null}
			currentChoice={budget?.choice ?? "NOT_CHOSEN"}
			pending={pending}
			serverError={serverError}
			onOpenChange={onOpenChange}
			onSubmit={onSubmit}
		/>
	);
}
