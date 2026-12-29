import { millisecondsInDay } from "date-fns/constants";

/** Today and the preceding six UTC days. A day without events has a count of zero. */
export function weekBuckets(days: { day: Date; amount: number }[], now: number) {
	const today = Math.floor(now / millisecondsInDay) * millisecondsInDay;
	const totals = new Map<number, number>();
	for (const { day, amount } of days) {
		const start = Math.floor(day.getTime() / millisecondsInDay) * millisecondsInDay;
		totals.set(start, (totals.get(start) ?? 0) + amount);
	}
	return Array.from({ length: 7 }, (_, i) => {
		const start = today - (6 - i) * millisecondsInDay;
		return { start, count: totals.get(start) ?? 0 };
	});
}
