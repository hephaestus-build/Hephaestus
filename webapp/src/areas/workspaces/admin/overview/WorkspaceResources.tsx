import { Link } from "@tanstack/react-router";
import { ClockIcon, CoinsIcon } from "lucide-react";
import type {
	PeriodUsage,
	MentoringActivity,
	WorkspaceRunDay,
	PeriodModelUsage,
} from "@/api/types.gen";
import type { ReviewTimingState } from "@/areas/reviews/admin/practice-reviews/ReviewTimeCard";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Collapsible, CollapsibleSummary, CollapsibleContent } from "@/components/ui/collapsible";
import { InlineLink } from "@/components/ui/inline-link";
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
import { ActivityRow } from "./ActivityRow";
import { groupsOf } from "./resource-groups";
import { byDate, type Timeline } from "./review-timeline";
import { runStopLabel } from "./run-outcomes";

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
function cost(models: Pick<PeriodModelUsage, "confirmedUsd" | "unmeasured">[]) {
	const amount = sum(models, (row) => row.confirmedUsd);
	const unknown = sum(models, (row) => row.unmeasured);
	if (models.length === 0) {
		return "—";
	}
	if (!unknown) {
		return formatCostUsd(amount);
	}
	return amount === 0 ? "Unavailable" : `${formatCostUsd(amount)} measured`;
}
interface ResourceProps {
	timeline?: Timeline;
	workspaceSlug?: string;
	timing: ReviewTimingState;
	usage: UsageState;
	activity?: MentoringActivity;
	previousActivity?: MentoringActivity;
	previousUsage?: PeriodUsage;
	previousName?: string;
}

/** Runs start in the period. Token use and charges belong to the day of the call. */
export function WorkspaceResources({
	timeline,
	workspaceSlug,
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
	const elapsed = (rows: WorkspaceRunDay[]) => sum(rows, (row) => row.elapsed ?? 0);
	const priorTime = previousActivity && elapsed(previousActivity.days);
	const measuredTime = seconds(days, "elapsed");
	const period = usage.status === "ready" ? usage.usage : undefined;
	const measured = timing.status === "ready" && !timing.stale ? timing.timing : undefined;
	return (
		<section aria-label="Resources" className="@container">
			<div className="mb-3 flex items-center justify-between">
				<h3 className="font-semibold">Resources</h3>
				{workspaceSlug !== undefined && (
					<InlineLink
						size="sm"
						render={<Link params={{ workspaceSlug }} to="/w/$workspaceSlug/admin/usage" />}
					>
						Usage and budget
					</InlineLink>
				)}
			</div>
			<div className="grid gap-x-10 gap-y-5 pb-5 @4xl:grid-cols-2">
				{timing.status === "error" && (
					<QueryErrorAlert title="We could not load review time" {...timing} />
				)}
				{usage.status === "error" && <QueryErrorAlert title="We could not load usage" {...usage} />}
				{(timing.status === "loading" || usage.status === "loading") && (
					<Skeleton className="h-10 w-full" />
				)}

				{period && models.length > 0 && (
					<ActivityRow
						layout="column"
						label="AI spend"
						icon={CoinsIcon}
						value={cost(period.totals)}
						comparison={spendChange(period, previousUsage, previousName)}
						timeline={timeline}
						rows={
							timeline &&
							byDate(timeline, models, (rows) =>
								rows.some((row) => row.unmeasured > 0) ||
								(rows.length === 0 && period.partialHistory)
									? null
									: sum(rows, (r) => r.confirmedUsd),
							)
						}
						formatValue={formatCostUsd}
					>
						<section aria-label="AI spend" className="flex flex-wrap gap-x-4 gap-y-1">
							{period.totals.map((row) => (
								<span key={row.funding}>
									{row.funding === "INSTANCE" ? "Shared" : "Workspace"}{" "}
									<strong>
										{row.unmeasured > 0 && row.confirmedUsd === 0
											? "Unavailable"
											: formatCostUsd(row.confirmedUsd)}
										{row.unmeasured > 0 && row.confirmedUsd > 0 ? " measured" : ""}
									</strong>
								</span>
							))}
							<span>{tokens(models).toLocaleString()} tokens</span>
						</section>
					</ActivityRow>
				)}
				{(days.length > 0 || measured) && (
					<ActivityRow
						layout="column"
						label="Run time"
						icon={ClockIcon}
						value={measuredTime}
						comparison={
							previousName !== undefined &&
							priorTime !== undefined &&
							priorTime > 0 &&
							measuredTime !== "—"
								? { current: elapsed(days), prior: priorTime, period: previousName }
								: undefined
						}
						timeline={measuredTime === "—" ? undefined : timeline}
						rows={
							timeline &&
							activity &&
							byDate(timeline, days, (rows) =>
								rows.length > 0 && rows.every((row) => row.elapsed === undefined)
									? null
									: sum(rows, (row) => row.elapsed ?? 0),
							)
						}
						formatValue={durationText}
					>
						<section aria-label="Review time" className="flex flex-wrap gap-x-4 gap-y-1">
							{activity && days.length > 0 && (
								<span>
									Total wait <strong>{seconds(days, "waiting")}</strong>
								</span>
							)}
							<div className="flex flex-wrap gap-x-3 text-xs text-muted-foreground empty:hidden">
								{measured?.queue.medianSeconds != null && (
									<span>Median review wait {durationText(measured.queue.medianSeconds)}</span>
								)}
								{measured?.model.medianSeconds != null && (
									<span>Median model time {durationText(measured.model.medianSeconds)}</span>
								)}
							</div>
						</section>
					</ActivityRow>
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
									<TableHead variant="body" scope="row" className="py-1 ps-0">
										<CollapsibleSummary>{name === "Review" ? "Reviews" : name}</CollapsibleSummary>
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
									<TableCell numeric className="pe-0 whitespace-normal">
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
													{sum(items, (row) => row.amount)} · {runStopLabel(reason)}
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
							<TableCell numeric className="pe-0 whitespace-normal">
								{period ? cost(period.totals) : "—"}
							</TableCell>
						</TableRow>
					</TableFooter>
				</Table>
			)}
			{usage.status === "ready" && models.length === 0 && (
				<p className="text-sm text-muted-foreground">No usage recorded.</p>
			)}
			{usage.status === "ready" && usage.usage.partialHistory && (
				<p className="text-sm text-muted-foreground">Earlier usage may have expired.</p>
			)}
		</section>
	);
}

const spend = (data: PeriodUsage) => sum(data.totals, (row) => row.confirmedUsd);

function spendChange(period?: PeriodUsage, previousUsage?: PeriodUsage, previousName?: string) {
	const currentSpend = period && spend(period);
	const priorSpend =
		period &&
		previousUsage &&
		!period.partialHistory &&
		!previousUsage.partialHistory &&
		previousUsage.to.getTime() === period.from.getTime() &&
		previousUsage.models.length > 0 &&
		![...previousUsage.totals, ...period.totals].some((row) => row.unmeasured > 0)
			? spend(previousUsage)
			: undefined;
	return currentSpend !== undefined && priorSpend !== undefined && previousName !== undefined
		? { current: currentSpend, prior: priorSpend, period: previousName }
		: undefined;
}
