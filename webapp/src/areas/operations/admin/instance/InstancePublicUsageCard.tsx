import { Link } from "@tanstack/react-router";
import { ChartColumn } from "lucide-react";
import { useId, useState } from "react";

import type { PublicUsageWithdrawal } from "@/api/types.gen";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
import {
	AlertDialog,
	AlertDialogAction,
	AlertDialogCancel,
	AlertDialogContent,
	AlertDialogDescription,
	AlertDialogFooter,
	AlertDialogHeader,
	AlertDialogTitle,
} from "@/components/ui/alert-dialog";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Field, FieldContent, FieldDescription, FieldLabel } from "@/components/ui/field";
import { Skeleton } from "@/components/ui/skeleton";
import { Switch } from "@/components/ui/switch";
import type { RefreshFailure } from "@/runtime/tanstack-query/infinite-list";

import { ServerDefault } from "./ServerDefault";

export type InstancePublicUsageState =
	| { status: "loading" }
	| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
	| {
			status: "ready";
			allowed: boolean;
			defaultAllowed: boolean;
			/** No admin saved a choice, so the default of the server applies. */
			usesDefault: boolean;
			pending: boolean;
			withdrawals: PublicUsageWithdrawal[];
			/** A stored withdrawal cannot be read: the page hides every figure and `withdrawals` is incomplete. */
			withdrawalsUnreadable: boolean;
			/** Set when the latest read failed, so `allowed` is the last known setting. */
			refreshFailure?: RefreshFailure;
	  };

export interface InstancePublicUsageCardProps {
	state: InstancePublicUsageState;
	/** Null removes the saved choice. */
	onAllowedChange: (allowed: boolean | null) => void;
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
	const [confirmed, setConfirmed] = useState<true | null>(true);
	const askToPublish = (choice: true | null) => {
		setConfirmed(choice);
		setConfirming(true);
	};
	return (
		<Card>
			<CardHeader>
				<CardTitle className="flex items-center gap-2">
					<ChartColumn className="size-4 text-muted-foreground" aria-hidden />
					Hephaestus in numbers
				</CardTitle>
				<CardDescription>
					A public page with the totals of this server, released once each half-year, with no
					sign-in. It names no person and no workspace.{" "}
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
										A saved withdrawal cannot be read, so the list below may be incomplete. Repair
										the stored withdrawals before you keep a copy of this list.
									</AlertDescription>
								</Alert>
							)}
						</AlertRegion>
						<Field orientation="horizontal">
							<FieldContent>
								<FieldLabel>Publish Hephaestus in numbers</FieldLabel>
								<FieldDescription>
									{state.allowed
										? "On. Anyone can read the released half-years."
										: "Off. Within 5 minutes, a new load of the page shows no figures."}
								</FieldDescription>
							</FieldContent>
							<Switch
								id={id}
								checked={state.allowed}
								data-agent-confirm="Publishes Hephaestus in numbers for anyone to read, or stops it."
								// The switch shows the saved value, so it refuses the change and asks for it instead.
								onCheckedChange={(next, details) => {
									details.cancel();
									if (next) {
										askToPublish(true);
									} else {
										onAllowedChange(false);
									}
								}}
								pending={state.pending}
							/>
						</Field>
						<ServerDefault
							defaultOn={state.defaultAllowed}
							inUse={state.usesDefault}
							pending={state.pending}
							subject="Hephaestus in numbers"
							onUse={() => {
								if (state.defaultAllowed && !state.allowed) {
									askToPublish(null);
								} else {
									onAllowedChange(null);
								}
							}}
						/>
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
				<AlertDialogContent>
					<AlertDialogHeader>
						<AlertDialogTitle>Publish Hephaestus in numbers?</AlertDialogTitle>
						<AlertDialogDescription>
							Anyone can read the released half-years at /usage, without sign-in, and keep a copy.
							You can turn the page off later, but a copy that someone kept stays with them.
						</AlertDialogDescription>
					</AlertDialogHeader>
					<AlertDialogFooter>
						<AlertDialogCancel>Keep it off</AlertDialogCancel>
						<AlertDialogAction
							onClick={() => {
								setConfirming(false);
								onAllowedChange(confirmed);
							}}
						>
							Publish figures
						</AlertDialogAction>
					</AlertDialogFooter>
				</AlertDialogContent>
			</AlertDialog>
		</Card>
	);
}
