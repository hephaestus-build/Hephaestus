import type {
	LlmBudgetChoice,
	LlmUnmeasuredUsage,
	LlmUsageByJobType,
	WorkspaceLlmUsageReport,
} from "@/api/types.gen";
import type { CapState } from "@/areas/ai-models/vocabulary/cap-state-defs";
import { PURSES, type Purse } from "@/areas/ai-models/vocabulary/purse-defs";
import { DATE_LOCALE, asDate, type DateLike } from "@/lib/dates";
import { formatCostUsd } from "@/lib/money";
import { formatNumber } from "@/lib/numbers";

export type LlmJobType = LlmUsageByJobType["jobType"];

const JOB_TYPE_LABELS: Record<LlmJobType, string> = {
	PRACTICE_REVIEW: "Practice review",
	CONVERSATION_TURN: "Conversation answer",
	MODEL_CAPABILITY_PROBE: "Model tool-choice test",
	REPORT_DRAFT: "Product feedback draft",
};

/** The label of a stored job type. Earlier months can hold job types that no current call writes, so they keep their stored name. */
export function jobTypeLabel(jobType: LlmJobType): string {
	return JOB_TYPE_LABELS[jobType] ?? jobType;
}

export interface PurseSpend {
	instanceTotalCostUsd: number;
	ownProviderTotalCostUsd: number;
}

export function spendOf(row: PurseSpend, purse: Purse): number {
	return purse === "SHARED" ? row.instanceTotalCostUsd : row.ownProviderTotalCostUsd;
}

// The ledger stores millionths of a dollar. Sum them before rounding for display.
export function breakdownSpend(rows: readonly PurseSpend[], purse: Purse): number {
	return (
		rows.reduce((total, row) => total + Math.round(spendOf(row, purse) * 1_000_000), 0) / 1_000_000
	);
}

/** Whether the report still lists any call of its month. */
export function hasBreakdown(report: WorkspaceLlmUsageReport): boolean {
	return report.byJobType.length > 0 || report.byDay.length > 0;
}

/** Whether the month's spend includes calls whose details have expired. Only the current month keeps that total. */
export function hasExpiredDetails(
	report: WorkspaceLlmUsageReport,
	purses: readonly Purse[],
	isCurrentMonth: boolean,
): boolean {
	return (
		isCurrentMonth &&
		purses.some((purse) => breakdownSpend(report.byJobType, purse) < spendOf(report, purse))
	);
}

export type PurseUnmeasured = Pick<
	WorkspaceLlmUsageReport,
	"instanceUnmeasured" | "ownProviderUnmeasured"
>;

export function unmeasuredOf(usage: PurseUnmeasured, purse: Purse): LlmUnmeasuredUsage {
	return purse === "SHARED" ? usage.instanceUnmeasured : usage.ownProviderUnmeasured;
}

/**
 * The most that a purse's unmeasured calls can cost. The cap counts it, but it is never an exact cost, so
 * it is never part of the spend figure. `undefined` when every call was measured.
 */
export function unmeasuredSpendText(unmeasured: LlmUnmeasuredUsage): string | undefined {
	if (unmeasured.calls === 0) {
		return undefined;
	}
	const calls = unmeasured.calls === 1 ? "1 call" : `${formatNumber(unmeasured.calls)} calls`;
	return `Up to ${formatCostUsd(unmeasured.upperBoundUsd)} more from ${calls} whose usage was not measured`;
}

export type PurseCaps = Pick<
	WorkspaceLlmUsageReport,
	| "instanceTotalCostUsd"
	| "instanceMonthlyBudgetUsd"
	| "instancePaused"
	| "instanceBudgetVerdict"
	| "instanceBudgetChoice"
	| "ownProviderTotalCostUsd"
	| "ownProviderMonthlyBudgetUsd"
	| "ownProviderPaused"
	| "ownProviderBudgetVerdict"
	| "ownProviderBudgetChoice"
	| "ownProviderInUse"
>;

export interface PurseCap {
	spendUsd: number;
	capUsd: number | undefined;
	paused: boolean;
	verdict: WorkspaceLlmUsageReport["instanceBudgetVerdict"];
	/** `undefined` for a provider that is not in use: nothing there needs a choice. */
	choice: LlmBudgetChoice | undefined;
}

// A cap cannot block a provider that is not in use.
export function purseCap(usage: PurseCaps, purse: Purse): PurseCap {
	if (purse === "SHARED") {
		return {
			spendUsd: usage.instanceTotalCostUsd,
			capUsd: usage.instanceMonthlyBudgetUsd,
			paused: usage.instancePaused,
			verdict: usage.instanceBudgetVerdict,
			choice: usage.instanceBudgetChoice,
		};
	}
	if (!usage.ownProviderInUse) {
		return {
			spendUsd: usage.ownProviderTotalCostUsd,
			capUsd: undefined,
			paused: false,
			verdict: "WITHIN",
			choice: undefined,
		};
	}
	return {
		spendUsd: usage.ownProviderTotalCostUsd,
		capUsd: usage.ownProviderMonthlyBudgetUsd,
		paused: usage.ownProviderPaused,
		verdict: usage.ownProviderBudgetVerdict,
		choice: usage.ownProviderBudgetChoice,
	};
}

export type UnchosenState = Extract<CapState, "NOT_CHOSEN" | "NO_LIMIT_NOT_CHOSEN_BY_PERSON">;

/** A budget that no person chose: nobody chose at all, or an upgrade kept it without a limit. */
export function unchosenState(choice: LlmBudgetChoice | undefined): UnchosenState | null {
	return choice === "NOT_CHOSEN" || choice === "NO_LIMIT_NOT_CHOSEN_BY_PERSON" ? choice : null;
}

const SHARED_ONLY: readonly Purse[] = ["SHARED"];

/** Provider use is server-owned; neither spend nor a cap can establish it. */
export function pursesOf(
	usage: Pick<WorkspaceLlmUsageReport, "ownProviderInUse">,
): readonly Purse[] {
	return usage.ownProviderInUse ? PURSES : SHARED_ONLY;
}

/** Unknown cost and absent runs cannot establish an average; a measured zero can. */
export function averageSpend(
	totalUsd: number,
	count: number,
	unpricedCount: number,
): number | null {
	if (count === 0 || (totalUsd === 0 && unpricedCount > 0)) {
		return null;
	}
	return totalUsd / count;
}

/** Current calendar month in UTC as ISO `yyyy-MM`. */
export function currentMonthUtc(): string {
	return new Date().toISOString().slice(0, 7);
}

/** Equality, never `>=`: a month past this one would otherwise get a live cap editor and rate. */
export function isCurrentMonthUtc(month: string): boolean {
	return month === currentMonthUtc();
}

/** ISO `yyyy-MM` compares lexicographically. Stays false *past* this month, unlike `!isCurrentMonthUtc`. */
export function canStepForwardFrom(month: string): boolean {
	return month < currentMonthUtc();
}

export function addMonths(month: string, delta: number): string {
	const [yearStr, monthStr] = month.split("-");
	const date = new Date(Date.UTC(Number(yearStr), Number(monthStr) - 1 + delta, 1));
	return date.toISOString().slice(0, 7);
}

export function formatMonthLabel(month: string): string {
	const [yearStr, monthStr] = month.split("-");
	return new Date(Date.UTC(Number(yearStr), Number(monthStr) - 1, 1)).toLocaleDateString(
		DATE_LOCALE,
		{ month: "long", year: "numeric", timeZone: "UTC" },
	);
}

/** A day bucket as `22 Jul`. An unparseable day renders a dash rather than `Invalid Date`. */
export function formatUsageDay(value: DateLike): string {
	const date = asDate(value);
	if (!date) {
		return "–";
	}
	return date.toLocaleDateString(DATE_LOCALE, {
		month: "short",
		day: "numeric",
		timeZone: "UTC",
	});
}

export function formatDayLabel(date: Date): string {
	return date.toLocaleDateString(DATE_LOCALE, {
		month: "long",
		day: "numeric",
		timeZone: "UTC",
	});
}

/** The day a pause lifts by itself: the first of the month after `month`, in UTC. */
export function budgetResetDayLabel(month: string): string {
	const next = addMonths(month, 1);
	const [yearStr, monthStr] = next.split("-");
	return formatDayLabel(new Date(Date.UTC(Number(yearStr), Number(monthStr) - 1, 1)));
}

/**
 * Share of a cap consumed. A $0 cap is a supported state ("paused immediately") and reads as 100%.
 *
 * Display only, and that is a rule: money is exact decimal on the server and binary64 here, so
 * nothing this returns may decide anything. Whether work is held back is `paused` on the payload.
 */
export function budgetUsedPercent(spendUsd: number, capUsd: number): number;
export function budgetUsedPercent(spendUsd: number, capUsd: number | undefined): number | undefined;
export function budgetUsedPercent(
	spendUsd: number,
	capUsd: number | undefined,
): number | undefined {
	if (capUsd == null) {
		return undefined;
	}
	return capUsd > 0 ? (spendUsd / capUsd) * 100 : 100;
}

export const BUDGET_WARN_PERCENT = 80;

export interface BudgetProjection {
	/** Spend at month end if the month's average daily pace holds. */
	projectedMonthEndUsd: number;
	/** `null` when the projected pace never reaches the cap. */
	reachedOn: Date | null;
}

/** One busy afternoon would project a wildly wrong month, so a projection needs some month behind it. */
const MIN_DAYS_ELAPSED_TO_PROJECT = 3;

/**
 * Straight-line burn-rate projection for a capped month: `spend / daysElapsed * daysInMonth`.
 * `null` means "say nothing" — the denominator is garbage, not a guess worth showing.
 */
export function projectBudget(
	spendUsd: number,
	capUsd: number | undefined,
	month: string,
	now: Date,
): BudgetProjection | null {
	if (capUsd == null || capUsd <= 0 || spendUsd <= 0 || spendUsd >= capUsd) {
		return null;
	}
	if (now.toISOString().slice(0, 7) !== month) {
		return null;
	}
	const daysElapsed = now.getUTCDate();
	if (daysElapsed < MIN_DAYS_ELAPSED_TO_PROJECT) {
		return null;
	}
	const [yearStr, monthStr] = month.split("-");
	const year = Number(yearStr);
	const monthIndex = Number(monthStr) - 1;
	// Day 0 of the following month is the last day of this one.
	const daysInMonth = new Date(Date.UTC(year, monthIndex + 1, 0)).getUTCDate();
	const dailyRate = spendUsd / daysElapsed;
	const projectedMonthEndUsd = dailyRate * daysInMonth;
	if (projectedMonthEndUsd < capUsd) {
		return { projectedMonthEndUsd, reachedOn: null };
	}
	const dayReached = Math.min(Math.max(Math.ceil(capUsd / dailyRate), daysElapsed), daysInMonth);
	return {
		projectedMonthEndUsd,
		reachedOn: new Date(Date.UTC(year, monthIndex, dayReached)),
	};
}

export const FIRST_COLUMN =
	"sticky left-0 z-1 bg-card after:absolute after:inset-y-0 after:right-0 after:w-px after:bg-border";

// Sticky total labels need an opaque background; translucent footer paint would let scrolled cells show through.
export const TOTAL_CELL = "bg-muted";

export const UNPRICED_RUNS = {
	label: "Unavailable cost",
	className: "min-w-24 whitespace-normal text-balance",
};

export const WIDE_ONLY = "hidden lg:table-cell";

export function dailySpendMatchesTotal(report: WorkspaceLlmUsageReport, purse: Purse) {
	return (
		report.byDay.length > 0 &&
		Math.round(spendOf(report, purse) * 1_000_000) ===
			Math.round(breakdownSpend(report.byDay, purse) * 1_000_000)
	);
}

export function workspaceBudgetProjection(
	report: WorkspaceLlmUsageReport,
	purse: Purse,
	now: Date,
): BudgetProjection | null {
	const { spendUsd, capUsd, paused, verdict } = purseCap(report, purse);
	if (
		paused ||
		verdict !== "WITHIN" ||
		(capUsd ?? 0) <= spendUsd ||
		report.unpricedEventCount !== 0 ||
		unmeasuredOf(report, purse).calls !== 0 ||
		!dailySpendMatchesTotal(report, purse) ||
		report.byDay.filter((row) => spendOf(row, purse) > 0).length < 2
	) {
		return null;
	}
	return projectBudget(spendUsd, capUsd, report.month, now);
}
