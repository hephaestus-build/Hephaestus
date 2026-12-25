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
			description="The most each new workspace can spend on shared models each month. It applies only to workspaces created after you save it. Enter $0 so that new workspaces make no paid model calls."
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
