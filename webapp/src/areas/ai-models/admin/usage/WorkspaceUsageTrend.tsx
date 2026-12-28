import { CartesianGrid, Line, LineChart, ReferenceLine, XAxis, YAxis } from "recharts";

import type { WorkspaceLlmUsageReport } from "@/api/types.gen";
import { PURSE_DEFS, type Purse } from "@/areas/ai-models/vocabulary/purse-defs";
import {
	ChartContainer,
	type ChartConfig,
	ChartTooltip,
	ChartTooltipContent,
} from "@/components/ui/chart";
import { InlineLink } from "@/components/ui/inline-link";
import { asDate } from "@/lib/dates";
import { formatCapUsd, formatCostUsd } from "@/lib/money";

import {
	addMonths,
	breakdownSpend,
	dailySpendMatchesTotal,
	formatDayLabel,
	formatMonthLabel,
	purseCap,
	spendOf,
	unmeasuredOf,
	workspaceBudgetProjection,
} from "./usage-utils";

const series = {
	confirmed: { label: "Confirmed to date", color: "var(--color-chart-1)" },
	daily: { label: "Confirmed that day", color: "var(--color-chart-1)" },
	estimated: { label: "At this pace", color: "var(--color-chart-1)" },
} satisfies ChartConfig;

function daysInMonth(month: string) {
	const next = new Date(`${addMonths(month, 1)}-01T00:00:00Z`);
	next.setUTCDate(0);
	return next.getUTCDate();
}

function dayAmounts(report: WorkspaceLlmUsageReport, purse: Purse) {
	return new Map(
		report.byDay.flatMap((row) => {
			const date = asDate(row.day);
			return date === undefined ? [] : [[date.getUTCDate(), spendOf(row, purse)] as const];
		}),
	);
}

function confirmedThrough(report: WorkspaceLlmUsageReport, purse: Purse, lastDay: number) {
	return breakdownSpend(
		report.byDay.filter((row) => (asDate(row.day)?.getUTCDate() ?? Infinity) <= lastDay),
		purse,
	);
}

export default function WorkspaceUsageTrend({
	report,
	purse,
	now,
	previous,
	daily = false,
}: {
	report: WorkspaceLlmUsageReport;
	purse: Purse;
	now: Date;
	previous?: WorkspaceLlmUsageReport;
	daily?: boolean;
}) {
	if (!dailySpendMatchesTotal(report, purse)) {
		return null;
	}

	const { month } = report;
	const lastDay = daysInMonth(month);
	const current = now.toISOString().slice(0, 7) === month;
	const through = current ? now.getUTCDate() : lastDay;
	const { spendUsd, capUsd } = purseCap(report, purse);
	const cap = current && !daily ? capUsd : undefined;
	const measured = report.unpricedEventCount === 0 && unmeasuredOf(report, purse).calls === 0;
	const projection =
		!daily && through < lastDay ? workspaceBudgetProjection(report, purse, now) : null;

	const amounts = dayAmounts(report, purse);
	let confirmedMicrodollars = 0;
	const points = Array.from({ length: lastDay + 1 }, (_, day) => {
		confirmedMicrodollars += Math.round((amounts.get(day) ?? 0) * 1_000_000);
		return {
			day,
			daily: day > 0 && day <= through ? (amounts.get(day) ?? 0) : null,
			confirmed: day <= through ? confirmedMicrodollars / 1_000_000 : null,
			estimated:
				projection !== null && day >= through
					? (projection.projectedMonthEndUsd * day) / lastDay
					: null,
		};
	});

	const comparable =
		measured &&
		previous !== undefined &&
		previous.month === addMonths(month, -1) &&
		dailySpendMatchesTotal(previous, purse) &&
		previous.unpricedEventCount === 0 &&
		unmeasuredOf(previous, purse).calls === 0 &&
		(purse === "SHARED" || previous.ownProviderInUse);
	const comparisonDay =
		current && previous ? Math.min(through, daysInMonth(previous.month)) : through;
	const heading = PURSE_DEFS[purse].label;
	const scaleMax = daily
		? Math.max(...amounts.values(), 0.01)
		: Math.max(1, cap ?? 0, projection?.projectedMonthEndUsd ?? 0, spendUsd);
	return (
		<div className="min-w-0 space-y-2">
			{daily ? (
				<h4 className="font-medium">{heading}</h4>
			) : (
				<h3 className="font-medium">{heading}</h3>
			)}
			<p className="text-sm text-muted-foreground">
				{formatCostUsd(spendUsd)} confirmed{cap === undefined ? "" : ` of ${formatCapUsd(cap)}`}.
				{projection !== null && (
					<>
						{" "}
						About {formatCostUsd(projection.projectedMonthEndUsd)} at month end if the daily average
						continues.
						{projection.reachedOn !== null && (
							<> The limit could be reached by {formatDayLabel(projection.reachedOn)}.</>
						)}
					</>
				)}
			</p>
			{comparable && (
				<p className="text-sm text-muted-foreground">
					{current
						? `${formatCostUsd(confirmedThrough(report, purse, comparisonDay))} this month through day ${comparisonDay}, compared with ${formatCostUsd(confirmedThrough(previous, purse, comparisonDay))} through the same day in ${formatMonthLabel(previous.month)}.`
						: `${formatCostUsd(spendOf(previous, purse))} confirmed in ${formatMonthLabel(previous.month)}.`}
				</p>
			)}
			<ChartContainer config={series} className="aspect-auto h-52 w-full overflow-hidden">
				<LineChart
					data={points}
					title={`${heading} ${daily ? "daily" : "confirmed"} spend in ${formatMonthLabel(month)}, USD`}
				>
					<CartesianGrid vertical={false} />
					<XAxis
						dataKey="day"
						ticks={[1, 7, 14, 21, lastDay]}
						type="number"
						domain={[daily ? 1 : 0, lastDay]}
						tickMargin={6}
					/>
					<YAxis
						tickFormatter={(value: number) => formatCapUsd(value)}
						width={60}
						domain={[0, scaleMax]}
					/>
					<ChartTooltip
						content={
							<ChartTooltipContent
								labelFormatter={(day) => (typeof day === "number" ? `Day ${day} (UTC)` : undefined)}
							/>
						}
					/>
					{cap !== undefined && (
						<ReferenceLine y={cap} stroke="var(--color-warning)" strokeDasharray="3 3" />
					)}
					{projection?.reachedOn != null && (
						<ReferenceLine
							x={projection.reachedOn.getUTCDate()}
							stroke="var(--color-warning)"
							strokeDasharray="3 3"
						/>
					)}
					<Line
						dataKey={daily ? "daily" : "confirmed"}
						stroke="var(--series-confirmed)"
						strokeWidth={2}
						dot={false}
						isAnimationActive={false}
					/>
					{projection !== null && (
						<Line
							dataKey="estimated"
							stroke="var(--series-estimated)"
							strokeDasharray="5 4"
							strokeWidth={2}
							dot={false}
							isAnimationActive={false}
						/>
					)}
				</LineChart>
			</ChartContainer>
			<p className="text-xs text-muted-foreground">
				Day of month (UTC) · USD
				{!daily && (
					<>
						{" "}
						· <InlineLink href="#daily-spend">Daily spend table</InlineLink>
					</>
				)}
			</p>
			{projection !== null && (
				<p className="text-xs text-muted-foreground">
					The estimate divides confirmed spend by the days elapsed in UTC, including today. The date
					is the first day when that daily average would reach the limit.
				</p>
			)}
		</div>
	);
}
