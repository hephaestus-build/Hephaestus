import { formatWeekdayDay } from "@/lib/dates";

interface DayGroup<TRow> {
	label: string;
	rows: TRow[];
}

/** Name days explicitly; a page left open across midnight must not retain a stale Today label. */
export function groupByDay<TRow>(
	rows: readonly TRow[],
	dateOf: (row: TRow) => Date,
	now: Date,
): DayGroup<TRow>[] {
	const days: DayGroup<TRow>[] = [];
	for (const row of rows) {
		const label = formatWeekdayDay(dateOf(row), now);
		const last = days.at(-1);
		if (last?.label === label) {
			last.rows.push(row);
		} else {
			days.push({ label, rows: [row] });
		}
	}
	return days;
}
