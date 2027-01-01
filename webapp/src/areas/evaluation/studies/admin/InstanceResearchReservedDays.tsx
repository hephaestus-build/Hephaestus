import { CalendarCheckIcon } from "lucide-react";
import { useId, useState } from "react";
import { LoadingRegion } from "@/components/ui/loading-region";

import type { ResearchReservedDays } from "@/api/types.gen";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Skeleton } from "@/components/ui/skeleton";
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import { problemStatusOf } from "@/lib/problem-detail";
import { hasText } from "@/lib/text";

import { InstanceResearchNarrowDaysDialog } from "./InstanceResearchNarrowDaysDialog";
import {
	InstanceResearchReserveDaysDialog,
	type ResearchDaysToReserve,
} from "./InstanceResearchReserveDaysDialog";
import { reservedDaysLabel } from "./research-labels";
import type { ResearchDayRange } from "./ResearchDayFields";

/** One reserved period as the server's last check returned it, with its workspace named for people. */
export type ResearchReservedPeriod = ResearchReservedDays & { workspaceLabel: string };

export type InstanceResearchReservedDaysState =
	| { status: "unchecked" }
	| { status: "loading" }
	| { status: "error"; error: unknown; pending: boolean }
	| {
			status: "ready";
			/** Identifies this server answer; a new check gives a new revision. */
			revision: number;
			periods: ResearchReservedPeriod[];
	  };

export interface InstanceResearchReservedDaysProps {
	state: InstanceResearchReservedDaysState;
	/** The workspaces whose days can be reserved. Empty until they are loaded. */
	workspaces: { id: string; label: string }[];
	/** A change is in flight. */
	pending: boolean;
	/** A change without a confirmed answer, or one that the server refused. */
	actionError?: unknown;
	onCheck: () => void;
	onReserve: (days: ResearchDaysToReserve) => void;
	onNarrow: (period: ResearchReservedPeriod, keep: ResearchDayRange[]) => void;
}

/** Only these answers prove that the server changed nothing. */
function isRefusal(error: unknown): boolean {
	const status = problemStatusOf(error);
	return status !== undefined && status >= 400 && status < 500;
}

/** The days that no new export may include, and the control over those without an export record. */
export function InstanceResearchReservedDays({
	state,
	workspaces,
	pending,
	actionError,
	onCheck,
	onReserve,
	onNarrow,
}: InstanceResearchReservedDaysProps) {
	const headingId = useId();
	// The list loads again after a change, so the button that opened the dialog leaves the page.
	const keepFocusOnPage = useFocusOnLeave(headingId);
	const [reserving, setReserving] = useState(false);
	const [narrowing, setNarrowing] = useState<
		{ period: ResearchReservedPeriod; revision: number } | undefined
	>();
	const checking = state.status === "loading" || (state.status === "error" && state.pending);
	// The dialog changes one period of one server answer; any later answer closes it.
	const active =
		narrowing !== undefined && state.status === "ready" && state.revision === narrowing.revision
			? narrowing.period
			: undefined;

	return (
		<Card>
			<CardHeader>
				<CardTitle>
					<h2 id={headingId} tabIndex={-1}>
						Reserved days
					</h2>
				</CardTitle>
				<CardDescription>
					No new export can include these days. The days of a recorded export stay reserved, also
					after you close its dataset. A restore can reserve more days than the missing export
					covers. You can change those.
				</CardDescription>
			</CardHeader>
			<CardContent className="space-y-4">
				<div className="flex flex-wrap gap-2">
					<Button pending={checking} variant="outline" onClick={onCheck}>
						{checking ? "Checking…" : "Check reserved days"}
					</Button>
					<Button
						variant="outline"
						pending={pending}
						disabled={workspaces.length === 0}
						onClick={() => setReserving(true)}
					>
						{pending ? "Saving…" : "Reserve days…"}
					</Button>
				</div>
				{actionError !== undefined && (
					<>
						<QueryErrorAlert
							error={actionError}
							title={
								isRefusal(actionError)
									? "Your change was not saved"
									: "We could not confirm whether the days changed"
							}
						/>
						<p className="text-sm text-muted-foreground">
							Check the list below before you try again.
						</p>
					</>
				)}
				{state.status === "unchecked" && (
					<p className="text-sm text-muted-foreground">
						Reserved days appear after you check. Each check loads the current records.
					</p>
				)}
				{state.status === "loading" && (
					<LoadingRegion label="Loading reserved days">
						<Skeleton className="h-24 w-full" />
					</LoadingRegion>
				)}
				{state.status === "error" && (
					<QueryErrorAlert
						error={state.error}
						title="We could not check the reserved days"
						pending={checking}
						onRetry={onCheck}
					/>
				)}
				{state.status === "ready" && state.periods.length === 0 && (
					<EmptyState
						icon={<CalendarCheckIcon />}
						title="No reserved days"
						headingLevel={3}
						description="Days appear here when an export, a restore or an admin reserves them."
					/>
				)}
				{state.status === "ready" && state.periods.length > 0 && (
					<Table aria-label="Reserved days">
						<TableHeader>
							<TableRow>
								<TableHead>Workspace</TableHead>
								<TableHead>Days (UTC)</TableHead>
								<TableHead>Why</TableHead>
								<TableHead>
									<span className="sr-only">Actions</span>
								</TableHead>
							</TableRow>
						</TableHeader>
						<TableBody>
							{state.periods.map((period) => {
								const days = reservedDaysLabel(period.days);
								return (
									<TableRow key={`${period.workspaceId}:${period.datasetId ?? ""}:${days}`}>
										<TableCell>{period.workspaceLabel}</TableCell>
										<TableCell>{days}</TableCell>
										<TableCell className="min-w-56 whitespace-normal">
											{hasText(period.datasetId) ? (
												<>
													Exported in dataset <code className="break-all">{period.datasetId}</code>
												</>
											) : (
												"No export record here"
											)}
										</TableCell>
										<TableCell className="text-right">
											{!hasText(period.datasetId) && (
												<Button
													ref={keepFocusOnPage}
													variant="outline"
													disabled={pending || checking}
													focusableWhenDisabled
													className="aria-disabled:opacity-50"
													aria-label={`Change ${days} of ${period.workspaceLabel}`}
													onClick={() => setNarrowing({ period, revision: state.revision })}
												>
													Change…
												</Button>
											)}
										</TableCell>
									</TableRow>
								);
							})}
						</TableBody>
					</Table>
				)}
				<InstanceResearchReserveDaysDialog
					open={reserving}
					onOpenChange={setReserving}
					workspaces={workspaces}
					onReserve={onReserve}
				/>
				{active !== undefined && (
					<InstanceResearchNarrowDaysDialog
						open
						onOpenChange={(open) => {
							if (!open) {
								setNarrowing(undefined);
							}
						}}
						workspaceLabel={active.workspaceLabel}
						reserved={active.days}
						onNarrow={(keep) => onNarrow(active, keep)}
					/>
				)}
			</CardContent>
		</Card>
	);
}
