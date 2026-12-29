import { Link } from "@tanstack/react-router";
import { ChartColumn } from "lucide-react";
import { useId, useState } from "react";

import type { PublicUsageWithdrawal } from "@/api/types.gen";
import { ConfirmDialogContent } from "@/components/patterns/forms/ConfirmDialog";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
import { AlertDialog } from "@/components/ui/alert-dialog";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Field, FieldContent, FieldDescription, FieldLabel } from "@/components/ui/field";
import { Skeleton } from "@/components/ui/skeleton";
import { Switch } from "@/components/ui/switch";
import type { RefreshFailure } from "@/runtime/tanstack-query/infinite-list";

export type InstancePublicUsageState =
	| { status: "loading" }
	| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
	| {
			status: "ready";
			allowed: boolean;
			pending: boolean;
			withdrawals: PublicUsageWithdrawal[];
			/** A stored withdrawal cannot be read: the page hides every figure and `withdrawals` is incomplete. */
			withdrawalsUnreadable: boolean;
			/** Set when the latest read failed, so `allowed` is the last known setting. */
			refreshFailure?: RefreshFailure;
	  };

export interface InstancePublicUsageCardProps {
	state: InstancePublicUsageState;
	onAllowedChange: (allowed: boolean) => void;
}

const FIGURE_LABELS: Record<NonNullable<PublicUsageWithdrawal["figure"]>, string> = {
	WORKSPACES: "Workspaces",
	REVIEWED_PEOPLE: "Developers whose work was reviewed",
	REVIEWED_WORK: "Reviewed work",
	PRACTICE_REVIEWS: "Practice reviews",
	FEEDBACK_DELIVERED: "Practice feedback delivered",
};

function withdrawalLabel({ period, figure }: PublicUsageWithdrawal): string {
	return figure === undefined
		? `${period}: the whole half-year`
		: `${period}: ${FIGURE_LABELS[figure] ?? figure}`;
}

/** Whether this server publishes Hephaestus in numbers, and what an instance admin withdrew from it. */
export function InstancePublicUsageCard({ state, onAllowedChange }: InstancePublicUsageCardProps) {
	const id = useId();
	// Turning the page on publishes every released half-year to anyone, so it asks first. Turning it off does not.
	const [confirming, setConfirming] = useState(false);
	return (
		<Card>
			<CardHeader>
				<CardTitle
					className="flex items-center gap-2"
					render={
						<h2>
							<ChartColumn className="size-4 text-muted-foreground" aria-hidden />
							Hephaestus in numbers
						</h2>
					}
				/>
				<CardDescription>
					Hephaestus can publish totals for this instance every six months without naming people or
					workspaces.{" "}
					<Link to="/usage" className="underline underline-offset-4 hover:text-foreground">
						Open the page
					</Link>
				</CardDescription>
			</CardHeader>
			<CardContent>
				{state.status === "loading" && <Skeleton className="h-10 rounded-lg" />}
				{state.status === "error" && (
					<QueryErrorAlert
						error={state.error}
						title="We could not load the Hephaestus in numbers setting"
						retrySubject="Hephaestus in numbers setting"
						pending={state.pending}
						onRetry={state.onRetry}
					/>
				)}
				{state.status === "ready" && (
					<div className="flex flex-col gap-3">
						{state.refreshFailure !== undefined && (
							<QueryErrorAlert
								title="This setting may be out of date"
								retrySubject="Hephaestus in numbers setting"
								{...state.refreshFailure}
							/>
						)}
						<AlertRegion>
							{state.withdrawalsUnreadable && (
								<Alert variant="warning">
									<AlertTitle>The page hides every figure</AlertTitle>
									<AlertDescription>
										We could not read a saved withdrawal. The list below may be incomplete. Repair
										the stored withdrawals before you copy the list.
									</AlertDescription>
								</Alert>
							)}
						</AlertRegion>
						<Field orientation="horizontal">
							<FieldContent>
								<FieldLabel>Publish Hephaestus in numbers</FieldLabel>
								{!state.withdrawalsUnreadable && (
									<FieldDescription>
										{" "}
										{state.allowed
											? "Anyone can see published totals without signing in."
											: "The page hides all figures within 5 minutes."}
									</FieldDescription>
								)}{" "}
							</FieldContent>
							<Switch
								id={id}
								checked={state.allowed}
								data-agent-confirm="Shows or hides published totals on the public page."
								// The switch shows the saved value, so it refuses the change and asks for it instead.
								onCheckedChange={(next, details) => {
									details.cancel();
									if (next) {
										setConfirming(true);
									} else {
										onAllowedChange(false);
									}
								}}
								pending={state.pending}
							/>
						</Field>
						{state.withdrawals.length > 0 && (
							<div className="flex flex-col gap-1 text-sm">
								<p className="font-medium">Withdrawn for good</p>
								<ul className="list-disc pl-5 text-muted-foreground">
									{state.withdrawals.map((withdrawal) => (
										<li key={`${withdrawal.period}/${withdrawal.figure ?? ""}`}>
											{withdrawalLabel(withdrawal)}
										</li>
									))}
								</ul>
							</div>
						)}
					</div>
				)}
			</CardContent>
			<AlertDialog open={confirming} onOpenChange={setConfirming}>
				<ConfirmDialogContent
					title="Publish Hephaestus in numbers?"
					description="Anyone can read the totals at /usage without signing in and keep a copy. Turning the page off later cannot recall those copies."
					confirmVariant="default"
					confirmLabel="Publish figures"
					cancelLabel="Keep it off"
					onConfirm={() => onAllowedChange(true)}
				/>
			</AlertDialog>
		</Card>
	);
}
