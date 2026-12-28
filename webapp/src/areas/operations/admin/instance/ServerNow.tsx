import { Link } from "@tanstack/react-router";
import { CircleAlertIcon, CircleCheckIcon, ClockIcon } from "lucide-react";
import { type ReactNode, useState } from "react";
import type {
	ServerHour,
	ServerQueueEntry,
	ServerOperations,
	ServerStage,
	ServerWorkspaceFlow,
} from "@/api/types.gen";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { ReviewFlowChart } from "@/components/patterns/metrics/ReviewFlowChart";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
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

type RenderReview = (entry: ServerQueueEntry, fallback: string) => ReactNode;
export type OperationsState = PanelState<{
	operations: ServerOperations;
	renderReview?: RenderReview;
}>;

function combined(flows: ServerWorkspaceFlow[]) {
	return (flows[0]?.hours ?? []).map((hour, index) => {
		const point: ServerHour = {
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
function total(hours: ServerHour[], key: "arrived" | "finished" | "failed") {
	return hours.reduce((sum, h) => sum + h[key], 0);
}
function open(flow: ServerWorkspaceFlow) {
	return flow.hours.at(-1)?.open ?? 0;
}
function outsideRange(stages: ServerStage[]) {
	return stages.some((s) => s.delayed);
}
function growing(hours: ServerHour[], stages: ServerStage[]) {
	const recent = hours.slice(-2);
	return (
		stages.some((s) => s.stage === "WAITING" && s.active > 0) &&
		recent.length === 2 &&
		recent.every((h) => h.arrived > h.finished + h.failed + h.other)
	);
}
function stalled(hours: ServerHour[], stages: ServerStage[], asOf: Date) {
	const recent = hours.slice(-2);
	return (
		recent.length === 2 &&
		total(recent, "finished") === 0 &&
		stages.some(
			(s) =>
				s.stage === "WAITING" &&
				s.active > 0 &&
				s.since != null &&
				asOf.getTime() - s.since.getTime() >= 7_200_000,
		)
	);
}
export function reviewHealth(flows: ServerWorkspaceFlow[], stages: ServerStage[], asOf: Date) {
	const pace = combined(flows);
	const recent = pace.slice(-2);
	const behind = growing(pace, stages);
	const blocked =
		stalled(pace, stages, asOf) || flows.some((f) => stalled(f.hours, f.stages, asOf));
	const slower = flows.filter((flow) => growing(flow.hours, flow.stages));
	const delayed = outsideRange(stages) || flows.some((flow) => outsideRange(flow.stages));
	const held = flows.some((w) => w.holds.length > 0);
	const idle = !pace.some((h) => h.arrived + h.open + h.finished + h.failed + h.other > 0);
	const issue =
		held || blocked || behind || slower.length > 0 || delayed || total(recent, "failed") > 0;
	return { pace, recent, behind, slower, delayed, held, blocked, idle, issue };
}

function WorkspaceRows({ flows, asOf }: { flows: ServerWorkspaceFlow[]; asOf: Date }) {
	const [expanded, setExpanded] = useState(false);
	const sorted = [...flows].sort(
		(a, b) =>
			Number(b.holds.length > 0) - Number(a.holds.length > 0) ||
			Number(outsideRange(b.stages)) - Number(outsideRange(a.stages)) ||
			Number(growing(b.hours, b.stages)) - Number(growing(a.hours, a.stages)) ||
			total(b.hours.slice(-2), "failed") - total(a.hours.slice(-2), "failed") ||
			open(b) - open(a) ||
			total(b.hours, "arrived") - total(a.hours, "arrived") ||
			a.name.localeCompare(b.name),
	);
	const rows = expanded ? sorted : sorted.slice(0, 8);
	const openPeak = Math.max(1, ...flows.flatMap((f) => f.hours.map((h) => h.open)));
	const peak = Math.max(
		1,
		...flows.flatMap((f) =>
			f.hours.map((h) => Math.max(h.arrived, h.finished + h.failed + h.other)),
		),
	);
	return (
		<div className="space-y-2">
			<Table aria-label="Reviews by workspace in the last six hours" className="@max-4xl:block">
				<TableHeader className="@max-4xl:sr-only">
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
				<TableBody className="@max-4xl:block">
					{rows.map((flow) => {
						const wait = flow.stages.find((s) => s.stage === "WAITING");
						const failed = total(flow.hours, "failed");
						const idle =
							flow.holds.length === 0 &&
							!flow.hours.some((h) => h.open + h.arrived + h.finished + h.failed + h.other > 0);
						return (
							<TableRow
								key={flow.workspaceId}
								className="@max-4xl:flex @max-4xl:flex-wrap @max-4xl:items-center @max-4xl:[&>td]:text-start"
							>
								<TableCell className="wrap-anywhere whitespace-normal @max-4xl:basis-full">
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
									{growing(flow.hours, flow.stages) && (
										<span className="block text-xs text-warning">Queue growing</span>
									)}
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
								{idle ? (
									<TableCell colSpan={6} className="text-muted-foreground">
										{flow.lastRequestAt ? (
											<>
												Last request <RelativeTime value={flow.lastRequestAt} />
											</>
										) : (
											"No requests yet"
										)}
									</TableCell>
								) : (
									<>
										<TableCell>
											<ReviewFlowChart
												compact
												scale={peak}
												openScale={openPeak}
												pace={flow.hours}
												stages={[]}
												asOf={asOf}
											/>
										</TableCell>
										<TableCell numeric>
											<span aria-hidden className="block text-xs text-muted-foreground @4xl:hidden">
												Requested
											</span>
											{total(flow.hours, "arrived")}
										</TableCell>
										<TableCell numeric>
											<span aria-hidden className="block text-xs text-muted-foreground @4xl:hidden">
												Completed
											</span>
											{total(flow.hours, "finished")}
										</TableCell>
										<TableCell numeric className={failed > 0 ? "text-destructive" : undefined}>
											<span aria-hidden className="block text-xs text-muted-foreground @4xl:hidden">
												Failed
											</span>
											{failed}
										</TableCell>
										<TableCell numeric>
											<span aria-hidden className="block text-xs text-muted-foreground @4xl:hidden">
												Open
											</span>
											{open(flow)}
										</TableCell>
										<TableCell
											numeric
											className={wait?.delayed === true ? "text-warning" : undefined}
										>
											<span aria-hidden className="block text-xs text-muted-foreground @4xl:hidden">
												Longest wait
											</span>
											{wait?.since ? elapsedTime(wait.since, asOf) : "—"}
										</TableCell>
									</>
								)}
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

function runName(
	run: ServerWorkspaceFlow["longest"][number],
	renderReview?: RenderReview,
): ReactNode {
	const fallback = run.kind === "SCAN" ? "Scan" : "Review";
	return run.queueEntry && renderReview ? renderReview(run.queueEntry, fallback) : fallback;
}

function SlowRuns({
	singleWorkspace = false,
	flows,
	asOf,
	renderReview,
}: {
	flows: ServerWorkspaceFlow[];
	singleWorkspace?: boolean;
	asOf: Date;
	renderReview?: RenderReview;
}) {
	const runs = flows
		.flatMap((flow) =>
			flow.longest.flatMap((run) => {
				if (!run.delayed) {
					return [];
				}
				const limit = flow.stages.find((s) => s.stage === run.stage)?.slow;
				return [{ flow, run, limit }];
			}),
		)
		.sort((a, b) => a.run.since.getTime() - b.run.since.getTime())
		.slice(0, 5);
	const hasCost = runs.some(({ run }) => run.confirmedUsd != null);
	if (runs.length === 0) {
		return null;
	}
	return (
		<div className="grid gap-2 border-t pt-4">
			<h4 className="font-semibold">Unusual runs</h4>
			<Table aria-label="Longest unusual runs" className="@max-4xl:block">
				<TableHeader className="@max-4xl:sr-only">
					<TableRow>
						{!singleWorkspace && <TableHead>Workspace</TableHead>}
						<TableHead>Review</TableHead>
						<TableHead>Stage</TableHead>
						<TableHead numeric>Time in stage</TableHead>
						<TableHead numeric>Usually under</TableHead>
						{hasCost && <TableHead numeric>Confirmed cost</TableHead>}
					</TableRow>
				</TableHeader>
				<TableBody className="@max-4xl:block">
					{runs.map(({ flow, run, limit }, index) => (
						<TableRow
							key={`${flow.workspaceId}-${run.requestedAt.getTime()}-${index}`}
							className="@max-4xl:flex @max-4xl:flex-wrap @max-4xl:items-center @max-4xl:[&>td]:min-w-0 @max-4xl:[&>td]:text-start @max-4xl:[&>td]:whitespace-normal @max-4xl:[&>td:nth-child(-n+2)]:basis-full"
						>
							{!singleWorkspace && (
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
							)}
							<TableCell>
								{runName(run, renderReview)}
								<span className="block text-xs text-muted-foreground">
									<RelativeTime value={run.requestedAt} />
								</span>
							</TableCell>
							<TableCell>
								<span aria-hidden className="block text-xs text-muted-foreground @4xl:hidden">
									Stage
								</span>
								{run.hold ? reviewHoldReasons[run.hold] : labels[run.stage]}
								{run.attempt >= 3 && <span className="block text-xs">Attempt {run.attempt}</span>}
							</TableCell>
							<TableCell numeric>
								<span aria-hidden className="block text-xs text-muted-foreground @4xl:hidden">
									Time in stage
								</span>
								{elapsedTime(run.since, asOf)}
							</TableCell>
							<TableCell numeric>
								<span aria-hidden className="block text-xs text-muted-foreground @4xl:hidden">
									Usually under
								</span>
								{limit === undefined ? "—" : stageTime(limit)}
							</TableCell>
							{hasCost && (
								<TableCell numeric>
									<span aria-hidden className="block text-xs text-muted-foreground @4xl:hidden">
										Confirmed cost
									</span>
									{run.confirmedUsd === undefined ? "—" : formatCostUsd(run.confirmedUsd)}
								</TableCell>
							)}
						</TableRow>
					))}
				</TableBody>
			</Table>
		</div>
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
		return (
			<div role="status" aria-busy="true">
				<span className="sr-only">Loading review flow</span>
				<Skeleton className="h-52" aria-hidden />
			</div>
		);
	}
	if (state.status === "error") {
		return (
			<QueryErrorAlert title="Couldn’t load review flow" {...state} retrySubject="review flow" />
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
	const { pace, recent, behind, slower, delayed, held, blocked, idle, issue } = reviewHealth(
		flows,
		stages,
		asOf,
	);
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
	} else if (slower.length > 0) {
		headline =
			slower.length === 1 && slower[0] !== undefined
				? `The queue grew in ${slower[0].name} in both of the last 2 hours`
				: `Queues grew in ${slower.length} workspaces in both of the last 2 hours`;
	}
	if (held || blocked) {
		headline = "Reviews are waiting";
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
				<ReviewFlowChart
					title={
						<>
							<Icon
								aria-hidden
								className={
									issue ? "size-4 shrink-0 text-warning" : "size-4 shrink-0 text-muted-foreground"
								}
							/>
							{headline}
						</>
					}
					asOf={asOf}
					pace={pace}
					blocked={blocked}
					failuresLink={
						workspace === undefined ? (
							<Link to="/admin/workspaces" search={{ reviews: "failed" }} />
						) : undefined
					}
					stages={stages.map((stage) => ({
						name: stage.stage,
						amount: stage.active,
						oldest: stage.since,
						p90: stage.slow,
						delayed: stage.delayed,
						median: stage.typical,
					}))}
				>
					{workspace &&
						!workspace.reviewModelAssigned &&
						!workspace.holds.some((h) => h.cause === "REVIEW_MODEL_UNBOUND") && (
							<p className="text-sm">
								No review model assigned. A workspace admin can assign one in AI models.
							</p>
						)}
					{workspace?.holds.map((h) => (
						<p key={h.cause} className="text-sm">
							{reviewHoldReasons[h.cause]} · {h.amount} {h.amount === 1 ? "review" : "reviews"} on
							hold
							{h.oldest && <> for {elapsedTime(h.oldest, asOf)}</>}.{" "}
							{h.cause === "BUDGET_EXHAUSTED" ? (
								<InlineLink render={<a href="#budget" />}>Check budget</InlineLink>
							) : (
								"A workspace admin can check the review settings."
							)}
						</p>
					))}

					{workspace === undefined && flows.length > 0 ? (
						<Card size="sm">
							<CardHeader>
								<CardTitle render={<h3>Workspace queues</h3>} />
							</CardHeader>
							<CardContent className="grid min-w-0 gap-4">
								<WorkspaceRows flows={flows} asOf={asOf} />
								<SlowRuns flows={flows} asOf={asOf} renderReview={state.renderReview} />
							</CardContent>
						</Card>
					) : (
						<SlowRuns singleWorkspace flows={flows} asOf={asOf} renderReview={state.renderReview} />
					)}
				</ReviewFlowChart>
			</Section>
			{workspace === undefined && <ServerServices operations={operations} />}
		</>
	);
}
