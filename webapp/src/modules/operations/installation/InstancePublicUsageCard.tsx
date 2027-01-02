import { Link } from "@tanstack/react-router";
import { ChartColumn } from "lucide-react";
import { useId, useState } from "react";

import { ConfirmDialogContent } from "@/components/patterns/forms/ConfirmDialog";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { AlertDialog } from "@/components/ui/alert-dialog";
import { Button } from "@/components/ui/button";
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
			/** False while the configuration of the server decides. */
			chosen: boolean;
			pending: boolean;
			/** Set when the latest read failed, so `allowed` is the last known setting. */
			refreshFailure?: RefreshFailure;
	  };

export interface InstancePublicUsageCardProps {
	state: InstancePublicUsageState;
	onAllowedChange: (allowed: boolean) => void;
	onReset: () => void;
}

/** Whether this installation publishes the Statistics page: one switch for all its organizations. */
export function InstancePublicUsageCard({
	state,
	onAllowedChange,
	onReset,
}: InstancePublicUsageCardProps) {
	const id = useId();
	// Turning the page on publishes the totals to anyone, so it asks first. Turning it off does not.
	const [confirming, setConfirming] = useState(false);
	return (
		<Card>
			<CardHeader>
				<CardTitle
					className="flex items-center gap-2"
					render={
						<h2>
							<ChartColumn className="size-4 text-muted-foreground" aria-hidden />
							Statistics
						</h2>
					}
				/>
				<CardDescription>
					Hephaestus can publish the current totals of all organizations on this server: workspaces,
					developers and reviewed work.{" "}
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
						title="We could not load the Statistics setting"
						retrySubject="Statistics setting"
						pending={state.pending}
						onRetry={state.onRetry}
					/>
				)}
				{state.status === "ready" && (
					<div className="flex flex-col gap-3">
						{state.refreshFailure !== undefined && (
							<QueryErrorAlert
								title="This setting may be out of date"
								retrySubject="Statistics setting"
								{...state.refreshFailure}
							/>
						)}
						<Field orientation="horizontal">
							<FieldContent>
								<FieldLabel>Publish statistics</FieldLabel>
								<FieldDescription>
									{state.allowed
										? "Anyone can see the totals without signing in."
										: "Nobody can see the totals."}
									{!state.chosen && " The server configuration sets this."}
								</FieldDescription>
							</FieldContent>
							<Switch
								id={id}
								checked={state.allowed}
								data-agent-confirm="Shows or hides the totals on the public page."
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
						{state.chosen && (
							<Button
								className="self-start"
								size="sm"
								variant="outline"
								disabled={state.pending}
								onClick={onReset}
							>
								Use the server configuration
							</Button>
						)}
					</div>
				)}
			</CardContent>
			<AlertDialog open={confirming} onOpenChange={setConfirming}>
				<ConfirmDialogContent
					title="Publish statistics?"
					description="Anyone can read the totals at /usage without signing in."
					confirmVariant="default"
					confirmLabel="Publish statistics"
					cancelLabel="Keep it off"
					onConfirm={() => onAllowedChange(true)}
				/>
			</AlertDialog>
		</Card>
	);
}
