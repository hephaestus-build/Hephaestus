import type {
	PeriodUsage,
	MentoringActivity,
	WorkspaceRunDay,
	PeriodModelUsage,
} from "@/api/types.gen";
import type { ReviewTimingState } from "@/areas/reviews/admin/practice-reviews/ReviewTimeCard";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { Collapsible, CollapsibleSummary, CollapsibleContent } from "@/components/ui/collapsible";
import { Skeleton } from "@/components/ui/skeleton";
import {
	Table,
	TableHeader,
	TableHead,
	TableRow,
	TableCell,
	TableFooter,
} from "@/components/ui/table";
import { durationText } from "@/lib/dates";
import { formatCostUsd } from "@/lib/money";
import type { PanelState } from "@/lib/panel-state";
import { groupsOf } from "./resource-groups";

export type UsageState = PanelState<{ usage: PeriodUsage }>;

const groups = ["Review", "Mentoring", "Calibration", "Other"] as const;
function group(operation: string) {
	switch (operation) {
		case "REVIEW": {
			return "Review";
		}
		case "TURN":
		case "FEEDBACK":
		case "MENTORING": {
			return "Mentoring";
		}
		case "CALIBRATION": {
			return "Calibration";
		}
		default: {
			return "Other";
		}
	}
}
function sum<T>(rows: T[], read: (row: T) => number) {
	return rows.reduce((acc, row) => acc + read(row), 0);
}
function seconds(rows: WorkspaceRunDay[], key: "waiting" | "elapsed") {
	return rows.some((row) => row[key] !== undefined)
		? durationText(sum(rows, (row) => row[key] ?? 0))
		: "—";
}
function tokens(models: PeriodModelUsage[]) {
	return sum(models, (row) => row.inputTokens + row.outputTokens);
}
function cost(models: PeriodModelUsage[]) {
	const amount = sum(models, (row) => row.confirmedUsd);
	const unknown = sum(models, (row) => row.unmeasured);
	if (models.length === 0) {
		return "—";
	}
	if (!unknown) {
		return formatCostUsd(amount);
	}
	return amount === 0 ? "Unavailable" : `${formatCostUsd(amount)} + unpriced`;
}
function change(current: number, previous: number, format = (n: number) => n.toLocaleString()) {
	const diff = current - previous;
	if (Math.abs(diff) < 1e-8) {
		return "No change";
	}
	return (diff > 0 ? "+" : "−") + format(Math.abs(diff));
}
function timeChange(
	current: WorkspaceRunDay[],
	previous: WorkspaceRunDay[],
	key: "waiting" | "elapsed",
) {
	if (
		!current.some((row) => row[key] !== undefined) ||
		!previous.some((row) => row[key] !== undefined)
	) {
		return "—";
	}
	return change(
		sum(current, (row) => row[key] ?? 0),
		sum(previous, (row) => row[key] ?? 0),
		durationText,
	);
}
function spendChange(current: PeriodModelUsage[], previous: PeriodModelUsage[]) {
	if (
		current.length === 0 ||
		previous.length === 0 ||
		[...current, ...previous].some((row) => row.unmeasured > 0)
	) {
		return "—";
	}
	return change(
		sum(current, (row) => row.confirmedUsd),
		sum(previous, (row) => row.confirmedUsd),
		formatCostUsd,
	);
}

interface ResourceProps {
	timing: ReviewTimingState;
	usage: UsageState;
	activity?: MentoringActivity;
	previousActivity?: MentoringActivity;
	previousUsage?: PeriodUsage;
	previousName?: string;
}

/** Runs start in the period. Token use and charges belong to the day of the call. */
export function WorkspaceResources({
	timing,
	usage,
	activity,
	previousActivity,
	previousUsage,
	previousName,
}: ResourceProps) {
	const days = activity?.days ?? [];
	const models = usage.status === "ready" ? usage.usage.models : [];
	const runs = sum(days, (row) => row.amount);
	const priorRuns = previousActivity ? sum(previousActivity.days, (row) => row.amount) : 0;
	const measured = timing.status === "ready" && !timing.stale ? timing.timing : undefined;
	const capacity = activity?.turnLimit;
	const inUse = activity?.active.filter(
		(row) => row.operation === "TURN" && row.state === "LEASED",
	).length;
	const compared =
		usage.status === "ready" &&
		!usage.usage.partialHistory &&
		previousUsage &&
		!previousUsage.partialHistory;
	return (
		<Card size="sm">
			<CardHeader>
				<CardTitle>Resources</CardTitle>
			</CardHeader>
			<CardContent className="@container space-y-3">
				{timing.status === "error" && (
					<QueryErrorAlert title="We could not load review time" {...timing} />
				)}
				{usage.status === "error" && <QueryErrorAlert title="We could not load usage" {...usage} />}
				{(timing.status === "loading" || usage.status === "loading") && (
					<Skeleton className="h-10 w-full" />
				)}
				<div className="flex flex-wrap items-baseline gap-x-6 gap-y-2 text-sm tabular-nums">
					{measured && (
						<section aria-label="Review time" className="flex flex-wrap gap-x-6">
							<span>
								Median review wait{" "}
								<strong>
									{measured.queue.medianSeconds === null
										? "—"
										: durationText(measured.queue.medianSeconds)}
								</strong>
							</span>
							<span>
								Median review model time{" "}
								<strong>
									{measured.model.medianSeconds === null
										? "—"
										: durationText(measured.model.medianSeconds)}
								</strong>
							</span>
						</section>
					)}
				</div>
				{(days.length > 0 || models.length > 0) && (
					<Table aria-label="Resources by operation">
						<TableHeader>
							<TableRow variant="static">
								<TableHead scope="col" className="ps-0">
									Operation
								</TableHead>
								<TableHead scope="col" numeric>
									Runs
								</TableHead>
								<TableHead scope="col" numeric className="hidden @2xl:table-cell">
									Total wait
								</TableHead>
								<TableHead scope="col" numeric className="hidden @2xl:table-cell">
									Total run time
								</TableHead>
								<TableHead scope="col" numeric className="hidden @2xl:table-cell">
									Tokens
								</TableHead>
								<TableHead scope="col" numeric className="pe-0">
									Spend
								</TableHead>
							</TableRow>
						</TableHeader>
						{groups.map((name) => {
							const rows = days.filter((day) => group(day.operation) === name);
							const calls = models.filter((model) => group(model.operation) === name);
							if (rows.length === 0 && calls.length === 0) {
								return null;
							}
							const failed = rows.filter(
								(day) =>
									day.outcome !== undefined &&
									!["COMPLETED", "HANDED_OFF", "CANCELLED"].includes(day.outcome),
							);
							const byModel = groupsOf(calls, (row) => JSON.stringify([row.funding, row.model]));
							return (
								<Collapsible key={name} render={<tbody />}>
									<TableRow variant="static">
										<TableHead variant="body" scope="row" className="ps-0">
											<CollapsibleSummary>
												{name === "Review" ? "Reviews" : name}
											</CollapsibleSummary>
										</TableHead>
										<TableCell numeric>{activity ? sum(rows, (row) => row.amount) : "—"}</TableCell>
										<TableCell numeric className="hidden @2xl:table-cell">
											{seconds(rows, "waiting")}
										</TableCell>
										<TableCell numeric className="hidden @2xl:table-cell">
											{seconds(rows, "elapsed")}
										</TableCell>
										<TableCell numeric className="hidden @2xl:table-cell">
											{calls.length > 0 ? tokens(calls).toLocaleString() : "—"}
										</TableCell>
										<TableCell numeric className="pe-0 wrap-anywhere whitespace-normal">
											{cost(calls)}
										</TableCell>
									</TableRow>
									<CollapsibleContent render={<TableRow variant="static" />}>
										<TableCell colSpan={6} className="space-y-2 bg-muted/30 whitespace-normal">
											<p className="@2xl:hidden">
												Total wait {seconds(rows, "waiting")} · Total run time{" "}
												{seconds(rows, "elapsed")} · Tokens{" "}
												{calls.length > 0 ? tokens(calls).toLocaleString() : "—"}
											</p>
											{activity && (
												<p>
													{sum(rows, (row) => row.retried)} retried ·{" "}
													{sum(failed, (row) => row.amount)} failed
												</p>
											)}
											{Array.from(
												groupsOf(failed, (row) => row.outcome),
												([reason, items]) => (
													<p key={reason}>
														{sum(items, (row) => row.amount)} ·{" "}
														{reason?.replaceAll("_", " ").toLowerCase()}
													</p>
												),
											)}
											<ul className="divide-y">
												{Array.from(byModel, ([id, items]) => (
													<li
														key={id}
														className="flex flex-wrap items-baseline justify-between gap-2 py-2 tabular-nums"
													>
														<span className="wrap-anywhere">
															{items[0]?.model ?? "Unknown model"} ·{" "}
															{items[0]?.funding === "INSTANCE" ? "Shared" : "Workspace"}
														</span>
														<span>
															{sum(items, (row) => row.inputTokens).toLocaleString()} input ·{" "}
															{sum(items, (row) => row.outputTokens).toLocaleString()} output tokens
														</span>
														<span>{cost(items)}</span>
													</li>
												))}
											</ul>
										</TableCell>
									</CollapsibleContent>
								</Collapsible>
							);
						})}
						<TableFooter>
							<TableRow variant="static">
								<TableHead variant="body" scope="row" className="ps-0">
									Total
								</TableHead>
								<TableCell numeric>{activity ? runs.toLocaleString() : "—"}</TableCell>
								<TableCell numeric className="hidden @2xl:table-cell">
									{seconds(days, "waiting")}
								</TableCell>
								<TableCell numeric className="hidden @2xl:table-cell">
									{seconds(days, "elapsed")}
								</TableCell>
								<TableCell numeric className="hidden @2xl:table-cell">
									{models.length > 0 ? tokens(models).toLocaleString() : "—"}
								</TableCell>
								<TableCell numeric className="pe-0 wrap-anywhere whitespace-normal">
									<section aria-label="AI spend">{cost(models)}</section>
								</TableCell>
							</TableRow>
							{previousActivity && previousName !== undefined && activity && (
								<TableRow variant="static">
									<TableHead variant="body" scope="row" className="ps-0">
										Compared with {previousName}
									</TableHead>
									<TableCell numeric className="whitespace-normal">
										{change(runs, priorRuns)}
									</TableCell>
									<TableCell numeric className="hidden @2xl:table-cell">
										{timeChange(days, previousActivity.days, "waiting")}
									</TableCell>
									<TableCell numeric className="hidden @2xl:table-cell">
										{timeChange(days, previousActivity.days, "elapsed")}
									</TableCell>
									<TableCell numeric className="hidden @2xl:table-cell">
										{compared === true && models.length > 0 && previousUsage.models.length > 0
											? change(tokens(models), tokens(previousUsage.models))
											: "—"}
									</TableCell>
									<TableCell numeric className="pe-0 wrap-anywhere whitespace-normal">
										{compared === true ? spendChange(models, previousUsage.models) : "—"}
									</TableCell>
								</TableRow>
							)}
						</TableFooter>
					</Table>
				)}
				{usage.status === "ready" && models.length === 0 && (
					<p className="text-sm text-muted-foreground">No usage recorded.</p>
				)}
				{usage.status === "ready" && usage.usage.partialHistory && (
					<p className="text-sm text-muted-foreground">Earlier usage may have expired.</p>
				)}
				{capacity !== undefined && (
					<p className="text-sm text-muted-foreground">
						This workspace uses {inUse} of {capacity} shared turn slots now.
					</p>
				)}
			</CardContent>
		</Card>
	);
}
