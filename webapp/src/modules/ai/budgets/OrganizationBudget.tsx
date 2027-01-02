import type { OrganizationLlmBudget } from "@/api/types.gen";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import {
	Card,
	CardContent,
	CardDescription,
	CardFooter,
	CardHeader,
	CardTitle,
} from "@/components/ui/card";
import { Skeleton } from "@/components/ui/skeleton";
import { formatCapUsd } from "@/lib/money";
import type { PanelState } from "@/lib/panel-state";

import { BudgetAmountDialog } from "@/modules/ai/budgets/BudgetAmountDialog";
import { FxSpendLine, type Fx } from "@/modules/ai/budgets/fx";
import { spendingText } from "@/modules/ai/usage/usage-utils";

export interface OrganizationBudgetProps {
	state: PanelState<{ budget: OrganizationLlmBudget }>;
	editing: boolean;
	pending: boolean;
	serverError?: string;
	fx?: Fx;
	onEdit: (open: boolean) => void;
	/** `null` removes the limit. */
	onSubmit: (amount: number | null) => void;
}

/** One limit for the whole organization. A budget of a workspace can only be tighter. */
export function OrganizationBudget({
	state,
	editing,
	pending,
	serverError,
	fx,
	onEdit,
	onSubmit,
}: OrganizationBudgetProps) {
	const budget = state.status === "ready" ? state.budget : undefined;
	const amount = budget?.monthlyBudgetUsd;
	return (
		<Card aria-busy={state.status === "loading" || undefined}>
			<CardHeader>
				<CardTitle>
					<h2>Organization limit</h2>
				</CardTitle>
				<CardDescription>
					One monthly limit for all workspaces and personal questions, on shared models and on the
					workspaces’ own providers. Each workspace also keeps its own budget.
				</CardDescription>
			</CardHeader>
			<CardContent className="space-y-3">
				{state.status === "loading" && <Skeleton className="h-5 w-48" />}
				{state.status === "error" && (
					<QueryErrorAlert
						error={state.error}
						title="We could not load the organization limit"
						pending={state.pending}
						onRetry={state.onRetry}
					/>
				)}
				{budget && (
					<>
						<div className="font-medium tabular-nums">
							{spendingText(budget)}
							<FxSpendLine usd={budget.confirmedCostUsd} fx={fx} />
						</div>
						<p>{amount == null ? "No limit" : `${formatCapUsd(amount)} per month`}</p>
						{budget.paused && (
							<p className="text-sm text-muted-foreground">
								Paid models are paused until the month ends or you raise the limit.
							</p>
						)}
					</>
				)}
			</CardContent>
			{budget && (
				<CardFooter>
					<Button size="sm" variant="outline" disabled={pending} onClick={() => onEdit(true)}>
						{amount == null ? "Set organization limit" : "Change organization limit"}
					</Button>
				</CardFooter>
			)}
			<BudgetAmountDialog
				open={editing && budget !== undefined}
				title="Organization limit"
				description="The most your organization can spend on AI each month. Enter $0 to pause paid models now. Choose No limit to remove the limit."
				fieldLabel="Monthly limit (USD)"
				submitLabel="Save limit"
				currentValueUsd={amount}
				currentChoice={amount == null ? "NO_LIMIT" : "LIMIT"}
				isCurrentMonth
				pending={pending}
				serverError={serverError}
				fx={fx}
				onOpenChange={onEdit}
				onSubmit={onSubmit}
			/>
		</Card>
	);
}
