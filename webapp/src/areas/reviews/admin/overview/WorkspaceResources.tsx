import { ClockIcon, CoinsIcon, BlocksIcon } from "lucide-react";
import type { ReactNode } from "react";
import type {
	PeriodUsage,
	MentoringActivity,
	WorkspaceRunDay,
	PeriodModelUsage,
} from "@/api/types.gen";
import type { ReviewTimingState } from "@/areas/reviews/admin/practice-reviews/ReviewTimeCard";
import { ActivityRow } from "@/components/patterns/metrics/ActivityRow";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { Meter } from "@/components/ui/meter";
import { Skeleton } from "@/components/ui/skeleton";
import { durationText } from "@/lib/dates";
import { formatCostUsd } from "@/lib/money";
import type { PanelState } from "@/lib/panel-state";
import { groupsOf } from "./resource-groups";
import { byDate, type Timeline } from "./review-timeline";

export type UsageState = PanelState<{ usage: PeriodUsage }>;

const groups = ["Reviews", "Mentoring", "Calibration", "Other"] as const;
function group(operation: string) {
	switch (operation) {
		case "REVIEW": {
			return "Reviews";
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
	return sum(
		models,
		(row) => row.inputTokens + row.cacheReadTokens + row.cacheWriteTokens + row.outputTokens,
	);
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
	budget?: ReactNode;
	timing: ReviewTimingState;
	usage: UsageState;
	activity?: MentoringActivity;
	previousActivity?: MentoringActivity;
	previousUsage?: PeriodUsage;
	previousName?: string;
}

function Shares({
	label,
	rows,
}: {
	label: string;
	rows: { name: string; amount: number | undefined; value: string }[];
}) {
	const total = sum(rows, (r) => r.amount ?? 0);
	return (
		<ul
			aria-label={label}
			className="grid grid-cols-[minmax(0,max-content)_minmax(2rem,1fr)_minmax(4.5rem,max-content)] items-center gap-x-3 gap-y-1.5 @sm:grid-cols-[7.5rem_minmax(2rem,1fr)_6rem]"
		>
			{rows.map(({ name, amount, value }) => (
				<li key={name} className="col-span-full grid grid-cols-subgrid items-center">
					<span className="wrap-anywhere">{name}</span>
					{total > 0 && amount !== undefined ? (
						<Meter aria-label={`${name} share of ${label}`} value={amount} max={total} />
					) : (
						<span />
					)}
					<span className="text-right font-medium wrap-anywhere">{value}</span>
				</li>
			))}
		</ul>
	);
}

function measuredTokens(rows: PeriodModelUsage[]) {
	const count = tokens(rows);
	return count === 0 && rows.some((r) => r.unmeasured > 0) ? null : count;
}
const elapsed = (rows: WorkspaceRunDay[]) => sum(rows, (r) => r.elapsed ?? 0);
const charges = (rows: PeriodModelUsage[]) => sum(rows, (r) => r.confirmedUsd);

function tokenShares(models: PeriodModelUsage[]) {
	const kinds = [
		["New input", "inputTokens"],
		["Cache reads", "cacheReadTokens"],
		["Cache writes", "cacheWriteTokens"],
		["Output", "outputTokens"],
	] as const;
	const measured = measuredTokens(models) !== null;
	return kinds.map(([name, field]) => {
		const count = sum(models, (r) => r[field]);
		return {
			name,
			amount: count,
			value: measured ? count.toLocaleString() : "—",
		};
	});
}
function spendRow(name: string, items: PeriodModelUsage[]) {
	const measured = items.some((r) => r.unmeasured === 0 || r.confirmedUsd > 0);
	return { name, amount: measured ? charges(items) : undefined, value: cost(items) };
}
function modelShares(models: PeriodModelUsage[]) {
	const shares = Array.from(
		groupsOf(models, (r) => r.model ?? "Unknown model"),
		([name, items]) => spendRow(name, items),
	);
	return shares.sort((a, b) => (b.amount ?? 0) - (a.amount ?? 0));
}

function breakdown<T extends { operation: string }>(rows: T[], format: (group: T[]) => string) {
	return Array.from(
		groupsOf(rows, (r) => group(r.operation)),
		([name, items]) => `${name} ${format(items)}`,
	).join(" · ");
}
function usageSeries(timeline: Timeline, period: PeriodUsage, unit: "usd" | "tokens") {
	return byDate(timeline, period.models, (rows) => {
		if (rows.length === 0) {
			return { count: period.partialHistory ? null : 0 };
		}
		if (unit === "tokens") {
			const summary = tokenShares(rows)
				.map((r) => `${r.name} ${r.value}`)
				.join(" · ");
			return { count: measuredTokens(rows), summary, detail: summary };
		}
		const summary = breakdown(rows, cost);
		return {
			count: rows.some((r) => r.unmeasured > 0) ? null : charges(rows),
			summary,
			detail: summary,
		};
	});
}
function timeSeries(timeline: Timeline, days: WorkspaceRunDay[]) {
	return byDate(timeline, days, (rows) => {
		const summary = breakdown(rows, (items) => seconds(items, "elapsed"));
		return {
			count:
				rows.length > 0 && rows.every((row) => row.elapsed === undefined) ? null : elapsed(rows),
			summary,
			detail: summary,
		};
	});
}
/** Runs count on their creation date. Token use and charges belong to the day of the call. */
export function WorkspaceResources({
	timeline,
	budget,
	timing,
	usage,
	activity,
	previousActivity,
	previousUsage,
	previousName,
}: ResourceProps) {
	const days = activity?.days ?? [];
	const models = usage.status === "ready" ? usage.usage.models : [];
	const spendShares = groups.flatMap((name) => {
		const calls = models.filter((r) => group(r.operation) === name);
		if (calls.length === 0) {
			return [];
		}
		return [spendRow(name, calls)];
	});
	const measured = timing.status === "ready" && !timing.stale ? timing.timing : undefined;
	const comment = measured?.total;
	const reasoning = sum(models, (r) => r.reasoningTokens);
	const timeShares = groups.flatMap((name) => {
		const rows = days.filter((r) => group(r.operation) === name);
		if (rows.length === 0) {
			return [];
		}
		return [
			{
				name,
				amount: rows.some((r) => r.elapsed !== undefined) ? elapsed(rows) : undefined,
				value: seconds(rows, "elapsed"),
			},
		];
	});
	const hasRunTime = days.some((row) => row.elapsed !== undefined);
	const period = usage.status === "ready" ? usage.usage : undefined;

	return (
		<Card size="sm" render={<section aria-label="Resources" />}>
			<CardHeader>
				<CardTitle render={<h3>Resources</h3>} />
			</CardHeader>
			<CardContent className="@container">
				<div className="divide-y">
					{timing.status === "error" && (
						<QueryErrorAlert title="We could not load review time" {...timing} />
					)}
					{usage.status === "error" && (
						<QueryErrorAlert title="We could not load usage" {...usage} />
					)}
					{(timing.status === "loading" || usage.status === "loading") && (
						<Skeleton className="h-10 w-full" />
					)}

					{period && models.length > 0 && (
						<>
							<ActivityRow
								align="start"
								label="AI spend"
								icon={CoinsIcon}
								value={cost(period.totals)}
								comparison={spendChange(period, previousUsage, previousName)}
								timeline={timeline}
								rows={timeline && usageSeries(timeline, period, "usd")}
								formatValue={formatCostUsd}
							>
								<section aria-label="AI spend" className="space-y-2">
									<Shares label="measured spend" rows={spendShares} />
									<div className="space-y-2 border-t pt-2">
										<h4 className="text-xs font-medium text-muted-foreground">Spend by model</h4>
										<Shares label="model spend" rows={modelShares(models)} />
									</div>
								</section>
							</ActivityRow>
							<ActivityRow
								align="start"
								label="Tokens"
								icon={BlocksIcon}
								timeline={timeline}
								value={measuredTokens(models)?.toLocaleString() ?? "Unavailable"}
								formatValue={(n) => n.toLocaleString()}
								rows={timeline && usageSeries(timeline, period, "tokens")}
							>
								<div className="space-y-1">
									<Shares label="tokens" rows={tokenShares(models)} />
									{reasoning > 0 && (
										<div className="ms-2 flex items-center justify-between gap-2 border-s ps-3 text-xs text-muted-foreground">
											<span>Reasoning within output</span>
											<span>{reasoning.toLocaleString()}</span>
										</div>
									)}
								</div>
							</ActivityRow>
						</>
					)}
					{(timeShares.length > 0 || comment?.medianSeconds != null) && (
						<ActivityRow
							align="start"
							accessory={
								days.some((row) => row.waiting !== undefined)
									? `Total wait ${seconds(days, "waiting")}`
									: undefined
							}
							label="Run time"
							icon={ClockIcon}
							value={seconds(days, "elapsed")}
							comparison={timeChange(days, previousActivity?.days, previousName)}
							timeline={hasRunTime ? timeline : undefined}
							rows={timeline && activity && timeSeries(timeline, days)}
							formatValue={durationText}
						>
							<div className="space-y-3">
								{timeShares.length > 0 && <Shares label="run time" rows={timeShares} />}
								{comment?.medianSeconds != null && (
									<div className="flex flex-wrap items-baseline justify-between gap-x-3 gap-y-1 not-first:border-t not-first:pt-2">
										<h4 className="font-medium">Time to first comment</h4>
										<dl className="flex flex-wrap gap-x-4 gap-y-1 text-xs">
											<div className="flex items-baseline gap-1">
												<dt className="text-muted-foreground">Median</dt>
												<dd className="font-medium">{durationText(comment.medianSeconds)}</dd>
											</div>
											{comment.p90Seconds != null && (
												<div className="flex items-baseline gap-1">
													<dt className="text-muted-foreground">Usually under</dt>
													<dd className="font-medium">{durationText(comment.p90Seconds)}</dd>
												</div>
											)}
										</dl>
									</div>
								)}
							</div>
						</ActivityRow>
					)}
					{budget}
				</div>
				{period && models.length === 0 && (
					<p className="text-sm text-muted-foreground">No usage recorded.</p>
				)}
				{period?.partialHistory === true && (
					<p className="text-sm text-muted-foreground">Earlier usage may have expired.</p>
				)}
			</CardContent>
		</Card>
	);
}

function timeChange(days: WorkspaceRunDay[], previous?: WorkspaceRunDay[], period?: string) {
	const prior = previous && elapsed(previous);
	return prior !== undefined &&
		prior > 0 &&
		period !== undefined &&
		days.some((row) => row.elapsed !== undefined)
		? { current: elapsed(days), prior, period }
		: undefined;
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
