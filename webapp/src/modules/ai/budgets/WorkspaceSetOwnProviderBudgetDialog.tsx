import type { LlmBudgetChoice } from "@/api/types.gen";

import { BudgetAmountDialog } from "@/modules/ai/budgets/BudgetAmountDialog";
import type { Fx } from "@/modules/ai/budgets/fx";

export interface WorkspaceSetOwnProviderBudgetDialogProps {
	open: boolean;
	/** The cap in force today, in USD; `null`/`undefined` when the budget has no amount. */
	currentCapUsd?: number | null;
	/** What the budget is today: a cap, no limit, or no choice yet. */
	currentChoice: LlmBudgetChoice;
	fx?: Fx;
	isCurrentMonth?: boolean;
	pending: boolean;
	serverError?: string | null;
	onOpenChange: (open: boolean) => void;
	/** `null` chooses "No limit". */
	onSubmit: (monthlyBudgetUsd: number | null) => void;
}

/**
 * Workspace-admin dialog for the cap on spend through the workspace's *own* provider — its own
 * money, so unlike the shared-model budget this one is theirs to choose. $0 pauses work on their
 * provider immediately; shared models are capped separately by the host.
 */
export function WorkspaceSetOwnProviderBudgetDialog({
	open,
	currentCapUsd,
	currentChoice,
	fx,
	isCurrentMonth,
	pending,
	serverError,
	onOpenChange,
	onSubmit,
}: WorkspaceSetOwnProviderBudgetDialogProps) {
	return (
		<BudgetAmountDialog
			open={open}
			title="Set your provider cap"
			description="The most this workspace can spend on its own provider each month. At the cap, work on your provider pauses until the month resets. Enter $0 to pause now."
			fieldLabel="Monthly cap (USD)"
			submitLabel="Save cap"
			currentValueUsd={currentCapUsd ?? null}
			currentChoice={currentChoice}
			fx={fx}
			isCurrentMonth={isCurrentMonth}
			pending={pending}
			serverError={serverError}
			onOpenChange={onOpenChange}
			onSubmit={onSubmit}
		/>
	);
}
