import type { AdminWorkspaceLlmUsage } from "@/api/types.gen";

import { BudgetAmountDialog } from "@/modules/ai/budgets/BudgetAmountDialog";
import type { Fx } from "@/modules/ai/budgets/fx";

export interface AdminSetBudgetDialogProps {
	/** `null` keeps the dialog closed. */
	workspace: AdminWorkspaceLlmUsage | null;
	/** From the report envelope, so the field's estimate uses the table's rate. */
	fx?: Fx;
	isCurrentMonth?: boolean;
	pending: boolean;
	serverError?: string | null;
	onOpenChange: (open: boolean) => void;
	/** `null` chooses "No limit". */
	onSubmit: (monthlyLlmBudgetUsd: number | null) => void;
}

/**
 * A workspace's monthly shared-model budget — the spend the *host* pays for. $0 pauses shared-model
 * work immediately; "No limit" leaves that spend without a limit. Spend on the workspace's own
 * provider is separate money with its own cap.
 */
export function AdminSetBudgetDialog({
	workspace,
	fx,
	isCurrentMonth,
	pending,
	serverError,
	onOpenChange,
	onSubmit,
}: AdminSetBudgetDialogProps) {
	return (
		<BudgetAmountDialog
			open={workspace !== null}
			title="Set shared-model budget"
			description={
				workspace === null ? null : (
					<>
						The most <strong>{workspace.displayName}</strong> ({workspace.workspaceSlug}) can spend
						on shared models each month. When the budget is reached, shared-model work pauses until
						the month resets. The workspace’s own provider is not affected. Enter $0 to pause now.
					</>
				)
			}
			fieldLabel="Monthly budget (USD)"
			submitLabel="Save budget"
			currentValueUsd={workspace?.instanceMonthlyBudgetUsd ?? null}
			currentChoice={workspace?.instanceBudgetChoice ?? "NOT_CHOSEN"}
			fx={fx}
			isCurrentMonth={isCurrentMonth}
			pending={pending}
			serverError={serverError}
			onOpenChange={onOpenChange}
			onSubmit={onSubmit}
		/>
	);
}
