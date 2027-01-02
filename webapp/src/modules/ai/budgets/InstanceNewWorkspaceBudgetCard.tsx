import type { NewWorkspaceBudget } from "@/api/types.gen";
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

export type NewWorkspaceBudgetState =
	| { status: "loading" }
	| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
	| {
			status: "ready";
			budget: NewWorkspaceBudget;
			/** The default is being cleared. */
			clearing: boolean;
			/** Opens the dialog that chooses an amount or No limit. */
			onChoose: () => void;
			onClear: () => void;
	  };

export interface InstanceNewWorkspaceBudgetCardProps {
	state: NewWorkspaceBudgetState;
}

const TITLE = "Budget for new workspaces";

/**
 * The shared-model budget that each new workspace starts with. The server copies it when it creates a
 * workspace, so a change never reaches a workspace that exists already.
 */
export function InstanceNewWorkspaceBudgetCard({ state }: InstanceNewWorkspaceBudgetCardProps) {
	return (
		<Card aria-busy={state.status === "loading" || undefined}>
			<CardHeader>
				<CardTitle>
					<h2>{TITLE}</h2>
				</CardTitle>
				<CardDescription>
					The shared-model budget that each new workspace starts with. It applies only to workspaces
					created after you save it. The admins of a workspace set the cap for its own provider.
				</CardDescription>
			</CardHeader>
			{state.status === "loading" && (
				<CardContent className="flex flex-col gap-2">
					<Skeleton className="h-5 w-32" />
					<Skeleton className="h-4 w-full" />
				</CardContent>
			)}
			{state.status === "error" && (
				<CardContent>
					<QueryErrorAlert
						error={state.error}
						title="We could not load the budget for new workspaces"
						pending={state.pending}
						onRetry={state.onRetry}
					/>
				</CardContent>
			)}
			{state.status === "ready" && <NewWorkspaceBudgetView {...state} />}
		</Card>
	);
}

function NewWorkspaceBudgetView({
	budget,
	clearing,
	onChoose,
	onClear,
}: Extract<NewWorkspaceBudgetState, { status: "ready" }>) {
	const isSet = budget.choice !== "NOT_CHOSEN";
	let value = "Not set";
	let meaning =
		"A new workspace starts without a shared-model budget. An organization admin chooses one for it.";
	if (budget.choice === "LIMIT") {
		value = `${formatCapUsd(budget.monthlyBudgetUsd)} each month`;
		meaning = "A new workspace starts with this limit on shared models.";
	} else if (budget.choice === "NO_LIMIT") {
		value = "No limit";
		meaning = "A new workspace starts with no limit on shared models.";
	}

	return (
		<>
			<CardContent className="flex flex-col gap-1">
				<p className="text-sm font-medium">{value}</p>
				<p className="text-sm text-muted-foreground">{meaning}</p>
			</CardContent>
			<CardFooter className="justify-end gap-2">
				{isSet && (
					<Button variant="outline" size="sm" pending={clearing} onClick={onClear}>
						Clear default
					</Button>
				)}
				<Button size="sm" disabled={clearing} onClick={onChoose}>
					{isSet ? "Change default" : "Set default"}
				</Button>
			</CardFooter>
		</>
	);
}
