import { Link } from "@tanstack/react-router";
import { ClockIcon, CoinsIcon, BlocksIcon, WalletIcon } from "lucide-react";
import type { ReactNode } from "react";
import type {
	PeriodUsage,
	MentoringActivity,
	WorkspaceRunDay,
	PeriodModelUsage,
} from "@/api/types.gen";
import { CapMeter } from "@/areas/ai-models/admin/usage/CapMeter";
import {
	formatMonthLabel,
	projectBudget,
	purseCap,
	pursesOf,
	unmeasuredOf,
	unmeasuredSpendText,
} from "@/areas/ai-models/admin/usage/usage-utils";
import type { UsageView } from "@/areas/ai-models/admin/usage/WorkspaceLlmUsagePage";
import { PURSE_DEFS } from "@/areas/ai-models/vocabulary/purse-defs";
import type { ReviewTimingState } from "@/areas/reviews/admin/practice-reviews/ReviewTimeCard";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { InlineLink } from "@/components/ui/inline-link";
import { Meter } from "@/components/ui/meter";
import { Skeleton } from "@/components/ui/skeleton";
import { useNow } from "@/hooks/use-now";
import { durationText } from "@/lib/dates";
import { formatCostUsd, formatCapUsd } from "@/lib/money";
import type { PanelState } from "@/lib/panel-state";
import { ActivityRow } from "./ActivityRow";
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
	workspaceSlug?: string;
	budget?: UsageView;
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
	rows: { name: string; amount: number | undefined; value: string; note?: ReactNode }[];
}) {
	const total = sum(rows, (r) => r.amount ?? 0);
	return (
		<ul
			aria-label={label}
			className="grid grid-cols-[minmax(0,max-content)_minmax(2rem,1fr)_minmax(4.5rem,max-content)] items-center gap-x-3 gap-y-1.5 @sm:grid-cols-[7.5rem_minmax(2rem,1fr)_6rem]"
		>
			{rows.map(({ name, amount, value, note }) => (
				<li key={name} className="col-span-full grid grid-cols-subgrid items-center">
					<span className="wrap-anywhere">{name}</span>
					{total > 0 && amount !== undefined ? (
						<Meter aria-label={`${name} share of ${label}`} value={amount} max={total} />
					) : (
						<span />
					)}
					<span className="text-right font-medium wrap-anywhere">{value}</span>
					{note !== undefined && (
						<span className="col-span-full text-xs text-muted-foreground">{note}</span>
					)}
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
const amount = (rows: WorkspaceRunDay[]) => sum(rows, (r) => r.amount);
const charges = (rows: PeriodModelUsage[]) => sum(rows, (r) => r.confirmedUsd);

function MonthlyBudget({ budget, workspaceSlug }: { budget: UsageView; workspaceSlug?: string }) {
	const now = useNow();
	if (budget.status === "loading") {
		return <Skeleton className="h-16 w-full" />;
	}
	if (budget.status === "error") {
		return <QueryErrorAlert title="We could not load this month’s budget" {...budget} />;
	}
	const { report } = budget;
	const title = (
		<>
			<WalletIcon aria-hidden className="size-4 text-muted-foreground" />
			Monthly budget
		</>
	);
	return (
		<div className="grid items-start gap-x-6 gap-y-3 py-4 text-sm tabular-nums @4xl:grid-cols-[11rem_minmax(0,1fr)]">
			<div className="flex flex-wrap items-center justify-between gap-1 @4xl:flex-col @4xl:items-start">
				<h3 className="flex items-center gap-2 font-semibold">
					{workspaceSlug === undefined ? (
						title
					) : (
						<InlineLink
							tone="action"
							render={<Link params={{ workspaceSlug }} to="/w/$workspaceSlug/admin/usage" />}
						>
							{title}
						</InlineLink>
					)}
				</h3>
				<span className="text-xs text-muted-foreground">{formatMonthLabel(report.month)}</span>
			</div>
			<div className="grid gap-x-8 gap-y-4 @2xl:grid-cols-2">
				{pursesOf(report).map((purse) => {
					const { label } = PURSE_DEFS[purse];
					const { spendUsd, capUsd, paused, choice, verdict } = purseCap(report, purse);
					const unmeasured = unmeasuredOf(report, purse);
					const pace =
						!paused &&
						verdict === "WITHIN" &&
						unmeasured.calls === 0 &&
						report.unpricedEventCount === 0
							? projectBudget(spendUsd, capUsd, report.month, new Date(now))
							: null;
					const limit = choice === "NOT_CHOSEN" ? "Budget not set" : "No limit";
					return (
						<div key={purse} className="space-y-2">
							<div className="flex flex-wrap items-baseline justify-between gap-x-2">
								<span>{label}</span>
								<span>
									<strong className="font-medium">{formatCostUsd(spendUsd)}</strong>{" "}
									{capUsd === undefined ? `· ${limit}` : `of ${formatCapUsd(capUsd)}`}
								</span>
							</div>
							{capUsd !== undefined && (
								<CapMeter
									label={`${label} budget used`}
									spendUsd={spendUsd}
									capUsd={capUsd}
									paused={paused}
								/>
							)}
							<div className="flex flex-wrap gap-x-2 text-xs text-muted-foreground empty:hidden">
								{paused && <strong>Paused</strong>}
								{verdict === "UNVERIFIABLE" && <span>Some costs are unavailable.</span>}
								{unmeasuredSpendText(unmeasured)}
								{pace && (
									<span>At this pace, {formatCostUsd(pace.projectedMonthEndUsd)} by month end</span>
								)}
							</div>
						</div>
					);
				})}
			</div>
		</div>
	);
}
function tokenShares(models: PeriodModelUsage[]) {
	const kinds = [
		["New input", "inputTokens"],
		["Cache reads", "cacheReadTokens"],
		["Cache writes", "cacheWriteTokens"],
		["Output", "outputTokens"],
	] as const;
	const reasoning = sum(models, (r) => r.reasoningTokens);
	const measured = measuredTokens(models) !== null;
	return kinds.map(([name, field]) => {
		const count = sum(models, (r) => r[field]);
		return {
			name,
			amount: count,
			value: measured ? count.toLocaleString() : "—",
			note:
				field === "outputTokens" && reasoning > 0
					? `Output includes ${reasoning.toLocaleString()} reasoning tokens`
					: undefined,
		};
	});
}
function modelShares(models: PeriodModelUsage[]) {
	const shares = Array.from(
		groupsOf(models, (r) => r.model ?? "Unknown model"),
		([name, items]) => {
			const payers = [
				...new Set(
					items.map((item) => (item.funding === "INSTANCE" ? "Shared models" : "Own provider")),
				),
			];
			return {
				name,
				amount: charges(items),
				value: cost(items),
				note: `${measuredTokens(items)?.toLocaleString() ?? "—"} tokens · ${payers.join(", ")}`,
			};
		},
	);
	return shares.sort((a, b) => b.amount - a.amount);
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
	workspaceSlug,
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
		const measuredCharge = calls.some((r) => r.unmeasured === 0 || r.confirmedUsd > 0);
		return [{ name, amount: measuredCharge ? charges(calls) : undefined, value: cost(calls) }];
	});
	const measured = timing.status === "ready" && !timing.stale ? timing.timing : undefined;
	const hasReviewTiming =
		measured?.queue.medianSeconds != null || measured?.model.medianSeconds != null;
	const timeShares = groups.flatMap((name) => {
		const rows = days.filter((r) => group(r.operation) === name);
		const reviewTiming = name === "Reviews" && hasReviewTiming;
		if (rows.length === 0 && !reviewTiming) {
			return [];
		}
		const retried = sum(rows, (r) => r.retried);
		const completed = rows.filter(
			(r) => r.outcome === "COMPLETED" && r.completionSeconds !== undefined,
		);
		const facts = [
			amount(rows) === 1 ? "1 run" : `${amount(rows)} runs`,
			rows.some((r) => r.waiting !== undefined) ? `${seconds(rows, "waiting")} waiting` : undefined,
			completed.length > 0
				? `${durationText(sum(completed, (r) => r.completionSeconds ?? 0) / amount(completed))} to finish on average`
				: undefined,
			retried > 0 ? `${retried} retried` : undefined,
		];
		return [
			{
				name,
				note: (
					<>
						{rows.length > 0 && facts.filter(Boolean).join(" · ")}
						{reviewTiming && (
							<span className="flex flex-wrap gap-x-3">
								{measured.queue.medianSeconds != null && (
									<span>Median review wait {durationText(measured.queue.medianSeconds)}</span>
								)}
								{measured.model.medianSeconds != null && (
									<span>Median model time {durationText(measured.model.medianSeconds)}</span>
								)}
							</span>
						)}
					</>
				),
				amount: rows.some((r) => r.elapsed !== undefined) ? elapsed(rows) : undefined,
				value: seconds(rows, "elapsed"),
			},
		];
	});

	const hasRunTime = days.some((row) => row.elapsed !== undefined);
	const period = usage.status === "ready" ? usage.usage : undefined;

	return (
		<section aria-label="Resources" className="@container">
			<h3 className="font-semibold">Resources</h3>
			<div className="divide-y">
				{timing.status === "error" && (
					<QueryErrorAlert title="We could not load review time" {...timing} />
				)}
				{usage.status === "error" && <QueryErrorAlert title="We could not load usage" {...usage} />}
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
							<Shares label="tokens" rows={tokenShares(models)} />
						</ActivityRow>
					</>
				)}
				{timeShares.length > 0 && (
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
						<Shares label="run time" rows={timeShares} />
					</ActivityRow>
				)}
				{budget && <MonthlyBudget budget={budget} workspaceSlug={workspaceSlug} />}
			</div>
			{period && models.length === 0 && (
				<p className="text-sm text-muted-foreground">No usage recorded.</p>
			)}
			{period?.partialHistory === true && (
				<p className="text-sm text-muted-foreground">Earlier usage may have expired.</p>
			)}
		</section>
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
