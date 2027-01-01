import type { AdminLlmUsageReport, InstallationUsage } from "@/api/types.gen";
import { Button } from "@/components/ui/button";
import {
	Card,
	CardContent,
	CardDescription,
	CardFooter,
	CardHeader,
	CardTitle,
} from "@/components/ui/card";
import { formatCapUsd, formatCostUsd } from "@/lib/money";

import { BudgetAmountDialog } from "@/areas/ai/budgets/BudgetAmountDialog";
import { FxSpendLine, type Fx } from "@/areas/ai/budgets/fx";

export interface InstallationBudgetProps {
	installation: InstallationUsage;
	organizations: AdminLlmUsageReport["organizations"];
	current: boolean;
	editing: boolean;
	pending: boolean;
	serverError?: string;
	fx?: Fx;
	onEdit: (open: boolean) => void;
	onClear: () => void;
	onSubmit: (amount: number | null) => void;
}

function spending(
	usage: Pick<
		InstallationBudgetProps["organizations"][number],
		"confirmedCostUsd" | "unmeasured" | "unknown"
	>,
) {
	const cost = formatCostUsd(usage.confirmedCostUsd);
	if (usage.unknown === true) {
		return `${cost} confirmed. Some costs are unknown.`;
	}
	if (usage.unmeasured.calls > 0) {
		return `${cost} confirmed, up to ${formatCostUsd(usage.unmeasured.upperBoundUsd)} more`;
	}
	return `${cost} confirmed`;
}

/** The installation pays for shared models. A workspace can also pay its own provider. */
export function InstallationBudget({
	installation,
	organizations,
	current,
	editing,
	pending,
	serverError,
	fx,
	onEdit,
	onClear,
	onSubmit,
}: InstallationBudgetProps) {
	const amount = installation.monthlyBudgetUsd;
	const unset = installation.choice === "NOT_CHOSEN";
	const noAmount = unset ? "NOT_CHOSEN" : "NO_LIMIT";
	let limit = unset ? "No budget set" : "No limit";
	if (amount != null) {
		limit = amount === 0 ? "Shared models paused" : `${formatCapUsd(amount)} per month`;
	}
	return (
		<Card>
			<CardHeader>
				<CardTitle>
					<h2>Installation budget</h2>
				</CardTitle>
				<CardDescription>
					Shared models across all organizations, including questions outside a workspace.
					Workspaces pay separately for their own providers.
				</CardDescription>
			</CardHeader>
			<CardContent className="space-y-3">
				<div className="font-medium tabular-nums">
					{spending(installation)}
					<FxSpendLine usd={installation.confirmedCostUsd} fx={fx} />
				</div>
				{current && <p>{limit}</p>}
				{organizations.length === 0 ? (
					<p className="text-sm text-muted-foreground">
						No organization used shared models this month.
					</p>
				) : (
					<details>
						<summary className="cursor-pointer text-sm font-medium">Costs by organization</summary>
						<dl className="mt-2 divide-y text-sm">
							{organizations.map((row) => (
								<div key={row.organizationId} className="flex flex-wrap justify-between gap-2 py-2">
									<dt>Organization {row.organizationId}</dt>
									<dd className="tabular-nums">
										{spending(row)}
										<FxSpendLine usd={row.confirmedCostUsd} fx={fx} />
									</dd>
								</div>
							))}
						</dl>
					</details>
				)}
			</CardContent>
			{current && (
				<CardFooter className="flex flex-wrap gap-2">
					<Button size="sm" variant="outline" disabled={pending} onClick={() => onEdit(true)}>
						{unset ? "Set installation budget" : "Change installation budget"}
					</Button>
					{amount == null && !unset && (
						<Button size="sm" variant="ghost" pending={pending} onClick={onClear}>
							Clear choice
						</Button>
					)}
				</CardFooter>
			)}
			<BudgetAmountDialog
				open={editing && current}
				title="Installation budget"
				description="Set a monthly limit for shared models. Enter $0 to pause them now. Choose No limit to remove the limit."
				fieldLabel="Monthly budget (USD)"
				submitLabel="Save budget"
				currentValueUsd={amount}
				currentChoice={amount == null ? noAmount : "LIMIT"}
				isCurrentMonth={current}
				pending={pending}
				serverError={serverError}
				fx={fx}
				onOpenChange={onEdit}
				onSubmit={onSubmit}
			/>
		</Card>
	);
}
