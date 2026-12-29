import type { PeriodModelUsage, WorkspaceRunDay } from "@/api/types.gen";
import { durationText } from "@/lib/dates";
import { formatCostUsd } from "@/lib/money";

import { groupsOf } from "./resource-groups";

export const groups = ["Reviews", "Mentoring", "Calibration", "Other"] as const;
export function group(operation: string) {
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
export function sum<T>(rows: T[], read: (row: T) => number) {
	return rows.reduce((acc, row) => acc + read(row), 0);
}
export function seconds(rows: WorkspaceRunDay[], key: "waiting" | "elapsed") {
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
export function cost(models: Pick<PeriodModelUsage, "confirmedUsd" | "unmeasured">[]) {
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
export function measuredTokens(rows: PeriodModelUsage[]) {
	const count = tokens(rows);
	return count === 0 && rows.some((r) => r.unmeasured > 0) ? null : count;
}
export const elapsed = (rows: WorkspaceRunDay[]) => sum(rows, (r) => r.elapsed ?? 0);
export const charges = (rows: PeriodModelUsage[]) => sum(rows, (r) => r.confirmedUsd);

export function tokenShares(models: PeriodModelUsage[]) {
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
export function spendRow(name: string, items: PeriodModelUsage[]) {
	const measured = items.some((r) => r.unmeasured === 0 || r.confirmedUsd > 0);
	return { name, amount: measured ? charges(items) : undefined, value: cost(items) };
}
export function modelShares(models: PeriodModelUsage[]) {
	const shares = Array.from(
		groupsOf(models, (r) => r.model ?? "Unknown model"),
		([name, items]) => spendRow(name, items),
	);
	return shares.sort((a, b) => (b.amount ?? 0) - (a.amount ?? 0));
}
