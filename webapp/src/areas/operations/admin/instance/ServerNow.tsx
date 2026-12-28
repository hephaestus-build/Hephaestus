import { Link } from "@tanstack/react-router";
import { CircleAlertIcon, CircleCheckIcon, ClockIcon } from "lucide-react";
import { useState } from "react";
import type {
	ReviewFlowHour,
	ServerOperations,
	ServerStage,
	ServerWorkspaceFlow,
} from "@/api/types.gen";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { ReviewFlowChart } from "@/components/patterns/metrics/ReviewFlowChart";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import { formatCostUsd } from "@/lib/money";
import type { PanelState } from "@/lib/panel-state";
import { elapsedTime, labels, stageTime, reviewHoldReasons } from "@/lib/review-flow";
import { ServerServices } from "./ServerServices";

export type OperationsState = PanelState<{ operations: ServerOperations }>;

function combined(flows: ServerWorkspaceFlow[]) {
	return (flows[0]?.hours ?? []).map((hour, index) => {
		const point: ReviewFlowHour = {
			start: hour.start,
			arrived: 0,
			finished: 0,
			failed: 0,
			other: 0,
			open: 0,
		};
		for (const flow of flows) {
			const entry = flow.hours[index];
			if (entry) {
				point.arrived += entry.arrived;
				point.finished += entry.finished;
				point.failed += entry.failed;
				point.other += entry.other;
				point.open += entry.open;
			}
		}
		return point;
	});
}
function total(hours: ReviewFlowHour[], key: "arrived" | "finished" | "failed") {
	return hours.reduce((sum, h) => sum + h[key], 0);
}
function open(flow: ServerWorkspaceFlow) {
	return flow.hours.at(-1)?.open ?? 0;
}
function outsideRange(stages: ServerStage[], asOf: Date) {
	return stages.some(
		(s) =>
			s.since !== undefined &&
			s.slow !== undefined &&
			asOf.getTime() - s.since.getTime() > 1000 * s.slow,
	);
}
function WorkspaceRows({ flows, asOf }: { flows: ServerWorkspaceFlow[]; asOf: Date }) {
	const [expanded, setExpanded] = useState(false);
	const sorted = [...flows].sort(
		(a, b) =>
			Number(b.holds.length > 0) - Number(a.holds.length > 0) ||
			Number(outsideRange(b.stages, asOf)) - Number(outsideRange(a.stages, asOf)) ||
			open(b) - open(a) ||
			total(b.hours, "arrived") - total(a.hours, "arrived") ||
			a.name.localeCompare(b.name),
	);
	const rows = expanded ? sorted : sorted.slice(0, 8);
	const peak = Math.max(
		1,
		...flows.flatMap((f) =>
			f.hours.map((h) => Math.max(h.arrived, h.finished + h.failed + h.other)),
		),
	);
	return (
		<div className="space-y-2">
			<Table aria-label="Reviews by workspace in the last six hours">
				<TableHeader>
					<TableRow>
						<TableHead>Workspace</TableHead>
						<TableHead>Last 6 hours</TableHead>
						<TableHead numeric>Requested</TableHead>
						<TableHead numeric>Completed</TableHead>
						<TableHead numeric>Failed</TableHead>
						<TableHead numeric>Open</TableHead>
						<TableHead numeric>Longest wait</TableHead>
					</TableRow>
				</TableHeader>
				<TableBody>
					{rows.map((flow) => {
						const wait = flow.stages.find((s) => s.stage === "WAITING");
						const failed = total(flow.hours, "failed");
						return (
							<TableRow key={flow.workspaceId}>
								<TableCell className="whitespace-normal">
									<InlineLink
										render={
											<Link
												to="/admin/workspaces/$workspaceId"
												params={{ workspaceId: String(flow.workspaceId) }}
											/>
										}
									>
										{flow.name}
									</InlineLink>
									{flow.holds.map((h) => (
										<span key={h.cause} className="block text-xs text-warning">
											{reviewHoldReasons[h.cause]}
											{h.oldest && (
												<>
													{" "}
													· <RelativeTime value={h.oldest} />
												</>
											)}
										</span>
									))}
								</TableCell>
								<TableCell>
									<ReviewFlowChart compact scale={peak} pace={flow.hours} stages={[]} asOf={asOf} />
								</TableCell>
								<TableCell numeric>{total(flow.hours, "arrived")}</TableCell>
								<TableCell numeric>{total(flow.hours, "finished")}</TableCell>
								<TableCell numeric className={failed > 0 ? "text-destructive" : undefined}>
									{failed}
								</TableCell>
								<TableCell numeric>{open(flow)}</TableCell>
								<TableCell
									numeric
									className={wait && outsideRange([wait], asOf) ? "text-warning" : undefined}
								>
									{wait?.since ? elapsedTime(wait.since, asOf) : "—"}
								</TableCell>
							</TableRow>
						);
					})}
				</TableBody>
			</Table>
			{flows.length > 8 && (
				<Button
					size="sm"
					variant="outline"

					onClick={() => setExpanded(!expanded)}
				>
					{expanded ? "Show fewer workspaces" : `Show all ${flows.length} workspaces`}
				</Button>
			)}
		</div>
	);
}

function SlowRuns({ flows, asOf }: { flows: ServerWorkspaceFlow[]; asOf: Date }) {
	const runs = flows
		.flatMap((flow) =>
			flow.longest.flatMap((run) => {
				const limit = flow.stages.find((s) => s.stage === run.stage)?.slow;
				const late = limit !== undefined && asOf.getTime() - run.since.getTime() > limit * 1000;
				return late || run.hold !== undefined || run.attempt >= 3 ? [{ flow, run, limit }] : [];
			}),
		)
		.sort((a, b) => a.run.since.getTime() - b.run.since.getTime())
		.slice(0, 5);
	if (runs.length === 0) {
		return null;
	}
	return (
		<Section level={3} title="Unusual runs">
			<Table aria-label="Longest unusual runs">
				<TableHeader>
					<TableRow>
						<TableHead>Workspace</TableHead>
						<TableHead>Review</TableHead>
						<TableHead>Stage</TableHead>
						<TableHead numeric>Time in stage</TableHead>
						<TableHead numeric>90% within</TableHead>
						<TableHead numeric>Confirmed cost</TableHead>
					</TableRow>
				</TableHeader>
				<TableBody>
					{runs.map(({ flow, run, limit }, index) => (
						<TableRow key={`${flow.workspaceId}-${run.requestedAt.getTime()}-${index}`}>
							<TableCell>
								<InlineLink
									render={
										<Link
											to="/admin/workspaces/$workspaceId"
											params={{ workspaceId: String(flow.workspaceId) }}
										/>
									}
								>
									{flow.name}
								</InlineLink>
							</TableCell>
							<TableCell>
								{run.kind === "SCAN" ? "Scan" : "Item"}
								<span className="block text-xs text-muted-foreground">
									<RelativeTime value={run.requestedAt} />
								</span>
							</TableCell>
							<TableCell>
								{run.hold ? reviewHoldReasons[run.hold] : labels[run.stage]}
								{run.attempt >= 3 && <span className="block text-xs">Attempt {run.attempt}</span>}
							</TableCell>
							<TableCell numeric>{elapsedTime(run.since, asOf)}</TableCell>
							<TableCell numeric>{limit === undefined ? "—" : stageTime(limit)}</TableCell>
							<TableCell numeric>
								{run.confirmedUsd === undefined ? "—" : formatCostUsd(run.confirmedUsd)}
							</TableCell>
						</TableRow>
					))}
				</TableBody>
			</Table>
		</Section>
	);
}

export function ServerNow({
	state,
	workspaceId,
}: {
	state: OperationsState;
	workspaceId?: number;
}) {
	if (state.status === "loading") {
		return <Skeleton className="h-52" aria-label="Loading review flow" />;
	}
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				title="We could not load review flow"
				{...state}
				retrySubject="review flow"
			/>
		);
	}
	const { operations } = state;
	const { asOf } = operations;
	const workspace = operations.workspaces.find((w) => w.workspaceId === workspaceId);
	if (workspaceId !== undefined && !workspace) {
		return null;
	}
	const flows = workspace ? [workspace] : operations.workspaces;
	const stages = workspace?.stages ?? operations.stages;
	const pace = combined(flows);
	const recent = pace.slice(-2);
	const behind =
		recent.length === 2 && recent.every((h) => h.arrived > h.finished + h.failed + h.other);
	const delayed = outsideRange(stages, asOf);
	const held = flows.some((w) => w.holds.length > 0);
	const idle = !pace.some((h) => h.arrived + h.open + h.finished + h.failed + h.other > 0);
	const issue = held || behind || delayed || total(recent, "failed") > 0;
	const idleIcon = idle ? ClockIcon : CircleCheckIcon;
	const Icon = issue ? CircleAlertIcon : idleIcon;
	let headline = "Keeping up";
	if (idle) {
		headline = "No reviews in the last 6 hours";
	} else if (total(recent, "failed") > 0) {
		headline = "Reviews failed in the last 2 hours";
	} else if ((pace.at(-1)?.open ?? 0) > 0) {
		headline = "Reviews in progress";
	}
	if (delayed) {
		headline = "A stage is taking longer than usual";
	}
	if (behind) {
		headline = "More reviews arrived than ended in both of the last 2 hours";
	}
	if (held) {
		headline = "Changes are waiting for review";
	}
	return (
		<>
			<Section
				title="Now"
				actions={
					<span className="text-xs text-muted-foreground">
						Checked <RelativeTime value={asOf} />
					</span>
				}
			>
				<div className="@container space-y-4">
					<h3 className="flex items-center gap-2 text-sm font-semibold">
						<Icon
							aria-hidden
							className={issue ? "size-4 text-warning" : "size-4 text-muted-foreground"}
						/>
						{headline}
					</h3>
					{workspace?.holds.map((h) => (
						<p key={h.cause} className="text-sm">
							{reviewHoldReasons[h.cause]} · {h.amount} {h.amount === 1 ? "change" : "changes"} on
							hold
							{h.oldest && (
								<>
									{" "}
									since <RelativeTime value={h.oldest} />
								</>
							)}
							.{" "}
							{h.cause === "BUDGET_EXHAUSTED" ? (
								<InlineLink render={<a href="#budget" />}>Check budget</InlineLink>
							) : (
								"A workspace admin can check the review settings."
							)}
						</p>
					))}
					{!idle && (
						<ReviewFlowChart
							asOf={asOf}
							pace={pace}
							stages={Object.keys(labels).map((name) => {
								const stage = stages.find((s) => s.stage === name);
								return {
									name,
									amount: stage?.active ?? 0,
									oldest: stage?.since,
									p90: stage?.slow,
									median: stage?.typical,
								};
							})}
						/>
					)}
					{workspace === undefined && flows.length > 0 && (
						<WorkspaceRows flows={flows} asOf={asOf} />
					)}
					<SlowRuns flows={flows} asOf={asOf} />
				</div>
			</Section>
			{workspace === undefined && <ServerServices operations={operations} />}
		</>
	);
}
