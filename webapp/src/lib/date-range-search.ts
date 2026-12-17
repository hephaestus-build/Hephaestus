import { addDays, format, parse, startOfDay } from "date-fns";
import { hasText } from "@/lib/text";

export interface DateRange {
	from: Date;
	to?: Date;
}

const DAY = "yyyy-MM-dd";

/**
 * A fixed reference keeps this module a pure function of the URL: `parse` only consults it for fields
 * the format omits, and `DAY` names every field down to the day, below which the setters take midnight.
 */
const DAY_PARSE_REFERENCE = new Date(0);

export function toDayParam(date: Date): string {
	return format(date, DAY);
}

export function fromDayParam(value: string | undefined): Date | undefined {
	if (!hasText(value)) {
		return undefined;
	}
	const parsed = parse(value, DAY, DAY_PARSE_REFERENCE);
	return Number.isNaN(parsed.getTime()) ? undefined : parsed;
}

export function toDateRange(search: { from?: string; to?: string }): DateRange | undefined {
	const from = fromDayParam(search.from);
	return from ? { from, to: fromDayParam(search.to) } : undefined;
}

export function fromDateRange(range: DateRange | undefined): { from?: string; to?: string } {
	return {
		from: range ? toDayParam(range.from) : undefined,
		to: range?.to ? toDayParam(range.to) : undefined,
	};
}

export function dayStartInstant(date: Date): Date {
	return startOfDay(date);
}

export function dayAfterInstant(date: Date): Date {
	return startOfDay(addDays(date, 1));
}

/** The UTC calendar day of an instant, as a day param: the day the practice review figures count. */
export function toUtcDayParam(date: Date): string {
	return date.toISOString().slice(0, DAY.length);
}

/** UTC midnight of the param's day, moved on by `days`. */
function utcMidnight(value: string | undefined, days: number): Date | undefined {
	const day = fromDayParam(value);
	return day && new Date(Date.UTC(day.getFullYear(), day.getMonth(), day.getDate() + days));
}

/** The instants of the whole UTC days that the params name, for the figures counted by UTC day. */
export function utcDayWindow(search: { from?: string; to?: string }): { from?: Date; to?: Date } {
	return { from: utcMidnight(search.from, 0), to: utcMidnight(search.to, 1) };
}
