import { cn } from "cn";
import { Fragment } from "react";

import type { WorkspaceLlmUsageReport } from "@/api/types.gen";
import type { Purse } from "@/areas/ai-models/vocabulary/purse-defs";
import {
	TableSkeleton,
	type TableSkeletonColumn,
	Table,
	TableBody,
	TableCaption,
	TableCell,
	TableFooter,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import { asDate } from "@/lib/dates";
import {
	type AverageDigits,
	averageFractionDigits,
	formatAverageUsd,
	formatCostUsd,
} from "@/lib/money";
import { formatNumber, formatOptionalNumber } from "@/lib/numbers";

import { MoneyCell } from "./MoneyCell";
import { PurseHeading } from "./PurseHeading";
import {
	averageSpend,
	breakdownSpend,
	dailySpendMatchesTotal,
	FIRST_COLUMN,
	formatUsageDay,
	jobTypeLabel,
	type PurseSpend,
	spendOf,
	TOTAL_CELL,
	UNPRICED_RUNS,
} from "./usage-utils";

function sumBy<T>(rows: readonly T[], pick: (row: T) => number): number {
	return rows.reduce((total, row) => total + pick(row), 0);
}

interface PurseFigures extends PurseSpend {
	runs: number;
	unpriced: number;
}

interface TrailingHead {
	label: string;
	className?: string;
}

interface PurseHeaderRowsProps {
	purses: readonly Purse[];
	leading: string;
	trailing: readonly TrailingHead[];
}

function PurseHeaderRows({ purses, leading, trailing }: PurseHeaderRowsProps) {
	return (
		<TableHeader>
			<TableRow variant="static">
				<TableHead scope="col" rowSpan={2} className={cn(FIRST_COLUMN, "w-full")}>
					{leading}
				</TableHead>
				{purses.map((purse) => (
					<TableHead key={purse} scope="col" colSpan={2} className="text-center">
						<PurseHeading purse={purse} />
					</TableHead>
				))}
				{trailing.map(({ label, className }) => (
					<TableHead key={label} scope="col" rowSpan={2} numeric className={className}>
						{label}
					</TableHead>
				))}
			</TableRow>
			<TableRow variant="static">
				{purses.map((purse) => (
					<PurseLeafHeads key={purse} />
				))}
			</TableRow>
		</TableHeader>
	);
}

function PurseLeafHeads() {
	return (
		<>
			<TableHead scope="col" numeric>
				Spend
			</TableHead>
			<TableHead scope="col" numeric>
				Avg per run
			</TableHead>
		</>
	);
}

function averageOf(figures: PurseFigures, purse: Purse): number | null {
	return averageSpend(spendOf(figures, purse), figures.runs, figures.unpriced);
}

type AverageColumnDigits = Record<Purse, AverageDigits>;

function averageColumnDigits(column: readonly PurseFigures[]): AverageColumnDigits {
	const digitsOf = (purse: Purse) =>
		averageFractionDigits(column.map((figures) => averageOf(figures, purse)));
	return { SHARED: digitsOf("SHARED"), OWN_PROVIDER: digitsOf("OWN_PROVIDER") };
}

interface PurseCellsProps {
	purses: readonly Purse[];
	figures: PurseFigures;
	digits: AverageColumnDigits;
	className?: string;
}

function PurseCells({ purses, figures, digits, className }: PurseCellsProps) {
	return purses.map((purse) => {
		const average = averageOf(figures, purse);
		return (
			<Fragment key={purse}>
				<TableCell numeric className={className}>
					<MoneyCell>{formatCostUsd(spendOf(figures, purse))}</MoneyCell>
				</TableCell>
				<TableCell numeric className={className}>
					<MoneyCell>
						{average === null ? null : formatAverageUsd(average, digits[purse])}
					</MoneyCell>
				</TableCell>
			</Fragment>
		);
	});
}

function EmptyRow({ columns }: { columns: number }) {
	return (
		<TableRow variant="static">
			<TableCell colSpan={columns} className="h-24 text-center text-muted-foreground">
				No usage
			</TableCell>
		</TableRow>
	);
}

const TOKEN_COLUMNS: TrailingHead[] = [
	{ label: "New input" },
	{ label: "Cache reads" },
	{ label: "Cache writes" },
	{ label: "Output" },
	{ label: "Reasoning within output" },
	{ label: "Calls" },
];

function skeletonColumns(
	purses: readonly Purse[],
	perPurse: number,
	trailing: readonly TrailingHead[],
) {
	return [
		{ width: "w-32", className: FIRST_COLUMN },
		...purses.flatMap(() =>
			Array.from({ length: perPurse }, () => ({ width: "w-16", numeric: true })),
		),
		...trailing.map(({ className }) => ({ width: "w-12", numeric: true, className })),
	] satisfies TableSkeletonColumn[];
}

export interface LlmUsageByJobTypeTableProps {
	/** Absent while the report loads. */
	report?: WorkspaceLlmUsageReport;
	/** The purses this page shows, the same on every table of it. */
	purses: readonly Purse[];
}

export function LlmUsageByJobTypeTable({ report, purses }: LlmUsageByJobTypeTableProps) {
	const rows = report?.byJobType;
	const hasUnpriced = rows?.some((row) => row.unpricedEventCount > 0) === true;
	const trailing: TrailingHead[] = [
		{ label: "Runs" },
		...(hasUnpriced ? [UNPRICED_RUNS] : []),
		...TOKEN_COLUMNS,
	];
	const rowFigures = (rows ?? []).map((row) => ({
		...row,
		runs: row.events,
		unpriced: row.unpricedEventCount,
	}));
	const total =
		report == null || rows == null || rows.length < 2
			? null
			: {
					instanceTotalCostUsd: breakdownSpend(rows, "SHARED"),
					ownProviderTotalCostUsd: breakdownSpend(rows, "OWN_PROVIDER"),
					runs: sumBy(rows, (row) => row.events),
					unpriced: report.unpricedEventCount,
					inputTokens: sumBy(rows, (row) => row.inputTokens),
					cacheReadTokens: sumBy(rows, (row) => row.cacheReadTokens),
					cacheWriteTokens: sumBy(rows, (row) => row.cacheWriteTokens),
					outputTokens: sumBy(rows, (row) => row.outputTokens),
					reasoningTokens: sumBy(rows, (row) => row.reasoningTokens),
					calls: sumBy(rows, (row) => row.totalCalls),
				};
	const digits = averageColumnDigits(total == null ? rowFigures : [...rowFigures, total]);

	return (
		<Table bordered aria-busy={rows == null || undefined}>
			<TableCaption className="sr-only">AI spend by run type</TableCaption>
			<PurseHeaderRows purses={purses} leading="Run type" trailing={trailing} />
			{rows == null ? (
				<TableSkeleton rows={3} columns={skeletonColumns(purses, 2, trailing)} />
			) : (
				<TableBody>
					{rows.length === 0 && <EmptyRow columns={1 + purses.length * 2 + trailing.length} />}
					{rowFigures.map((row) => (
						<TableRow key={row.jobType} variant="static">
							<TableCell className={cn(FIRST_COLUMN, "font-medium")}>
								{jobTypeLabel(row.jobType)}
							</TableCell>
							<PurseCells purses={purses} figures={row} digits={digits} />
							<TableCell numeric>{formatNumber(row.events)}</TableCell>
							{hasUnpriced && <TableCell numeric>{formatNumber(row.unpricedEventCount)}</TableCell>}
							<TableCell numeric>{formatOptionalNumber(row.inputTokens)}</TableCell>
							<TableCell numeric>{formatOptionalNumber(row.cacheReadTokens)}</TableCell>
							<TableCell numeric>{formatOptionalNumber(row.cacheWriteTokens)}</TableCell>
							<TableCell numeric>{formatOptionalNumber(row.outputTokens)}</TableCell>
							<TableCell numeric>{formatNumber(row.reasoningTokens)}</TableCell>
							<TableCell numeric>{formatNumber(row.totalCalls)}</TableCell>
						</TableRow>
					))}
				</TableBody>
			)}
			{total != null && (
				<TableFooter>
					<TableRow variant="static">
						<TotalHead />
						<PurseCells purses={purses} figures={total} digits={digits} className={TOTAL_CELL} />
						<TableCell numeric className={TOTAL_CELL}>
							{formatNumber(total.runs)}
						</TableCell>
						{hasUnpriced && (
							<TableCell numeric className={TOTAL_CELL}>
								{formatNumber(total.unpriced)}
							</TableCell>
						)}
						<TableCell numeric className={TOTAL_CELL}>
							{formatOptionalNumber(total.inputTokens)}
						</TableCell>
						<TableCell numeric className={TOTAL_CELL}>
							{formatOptionalNumber(total.cacheReadTokens)}
						</TableCell>
						<TableCell numeric className={TOTAL_CELL}>
							{formatOptionalNumber(total.cacheWriteTokens)}
						</TableCell>
						<TableCell numeric className={TOTAL_CELL}>
							{formatOptionalNumber(total.outputTokens)}
						</TableCell>
						<TableCell numeric className={TOTAL_CELL}>
							{formatNumber(total.reasoningTokens)}
						</TableCell>
						<TableCell numeric className={TOTAL_CELL}>
							{formatNumber(total.calls)}
						</TableCell>
					</TableRow>
				</TableFooter>
			)}
		</Table>
	);
}

function TotalHead() {
	return (
		<TableHead scope="row" className={cn(FIRST_COLUMN, TOTAL_CELL)}>
			Total
		</TableHead>
	);
}

export interface LlmUsageByDayTableProps {
	/** Absent while the report loads. */
	report?: WorkspaceLlmUsageReport;
	/** The purses this page shows, the same on every table of it. */
	purses: readonly Purse[];
}

export function LlmUsageByDayTable({ report, purses }: LlmUsageByDayTableProps) {
	const rows = report?.byDay;
	const cumulative =
		report === undefined ? [] : purses.filter((purse) => dailySpendMatchesTotal(report, purse));
	const hasUnpriced = rows?.some((row) => row.unpricedEventCount > 0) === true;
	const trailing: TrailingHead[] = [{ label: "Runs" }, ...(hasUnpriced ? [UNPRICED_RUNS] : [])];
	const total =
		report == null || rows == null || rows.length < 2
			? null
			: {
					instanceTotalCostUsd: breakdownSpend(rows, "SHARED"),
					ownProviderTotalCostUsd: breakdownSpend(rows, "OWN_PROVIDER"),
					runs: sumBy(rows, (row) => row.events),
					unpriced: report.unpricedEventCount,
				};

	return (
		<Table bordered aria-busy={rows == null || undefined}>
			<TableCaption className="sr-only">AI spend by day</TableCaption>
			<TableHeader>
				<TableRow variant="static">
					<TableHead scope="col" className={cn(FIRST_COLUMN, "w-full")}>
						Day
					</TableHead>
					{purses.map((purse) => (
						<TableHead key={purse} scope="col" numeric>
							<PurseHeading purse={purse} />
						</TableHead>
					))}
					{cumulative.map((purse) => (
						<TableHead key={purse} scope="col" numeric>
							<PurseHeading purse={purse} /> to date
						</TableHead>
					))}
					{trailing.map(({ label, className }) => (
						<TableHead key={label} scope="col" numeric className={className}>
							{label}
						</TableHead>
					))}
				</TableRow>
			</TableHeader>
			{rows == null ? (
				<TableSkeleton rows={3} columns={skeletonColumns(purses, 1, trailing)} />
			) : (
				<TableBody>
					{rows.length === 0 && (
						<EmptyRow columns={1 + purses.length + cumulative.length + trailing.length} />
					)}
					{rows.map((row) => (
						<TableRow key={String(row.day)} variant="static">
							<TableCell className={cn(FIRST_COLUMN, "font-medium")}>
								{formatUsageDay(row.day)}
							</TableCell>
							<DaySpendCells purses={purses} figures={row} />
							{cumulative.map((purse) => (
								<TableCell key={purse} numeric>
									<MoneyCell>
										{formatCostUsd(
											breakdownSpend(
												rows.filter(
													(earlier) =>
														(asDate(earlier.day)?.getTime() ?? Infinity) <=
														(asDate(row.day)?.getTime() ?? -Infinity),
												),
												purse,
											),
										)}
									</MoneyCell>
								</TableCell>
							))}
							<TableCell numeric>{formatNumber(row.events)}</TableCell>
							{hasUnpriced && <TableCell numeric>{formatNumber(row.unpricedEventCount)}</TableCell>}
						</TableRow>
					))}
				</TableBody>
			)}
			{total != null && (
				<TableFooter>
					<TableRow variant="static">
						<TotalHead />
						<DaySpendCells purses={purses} figures={total} className={TOTAL_CELL} />
						<DaySpendCells purses={cumulative} figures={total} className={TOTAL_CELL} />
						<TableCell numeric className={TOTAL_CELL}>
							{formatNumber(total.runs)}
						</TableCell>
						{hasUnpriced && (
							<TableCell numeric className={TOTAL_CELL}>
								{formatNumber(total.unpriced)}
							</TableCell>
						)}
					</TableRow>
				</TableFooter>
			)}
		</Table>
	);
}

function DaySpendCells({
	purses,
	figures,
	className,
}: {
	purses: readonly Purse[];
	figures: PurseSpend;
	className?: string;
}) {
	return purses.map((purse) => (
		<TableCell key={purse} numeric className={className}>
			<MoneyCell>{formatCostUsd(spendOf(figures, purse))}</MoneyCell>
		</TableCell>
	));
}
