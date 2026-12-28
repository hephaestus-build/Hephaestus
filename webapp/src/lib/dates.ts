import { formatDistance, isSameDay, isSameMonth, isSameYear } from "date-fns";

export const DATE_LOCALE = "en-GB";

const DATE_TIME_FORMAT = new Intl.DateTimeFormat(DATE_LOCALE, {
	day: "numeric",
	month: "short",
	year: "numeric",
	hour: "numeric",
	minute: "2-digit",
	second: "2-digit",
	hour12: true,
});

export function formatDateTime(date: Date): string {
	return DATE_TIME_FORMAT.format(date);
}

const SHORT_MONTH_FORMAT = new Intl.DateTimeFormat("en-US", { month: "short" });
const LOG_TIME_FORMAT = new Intl.DateTimeFormat(DATE_LOCALE, {
	hour: "2-digit",
	minute: "2-digit",
	second: "2-digit",
	hourCycle: "h23",
});

/** Match the local time shown in run histories, with seconds on a 24-hour clock. */
export function formatLogTime(date: Date): string {
	return `${date.getDate()} ${SHORT_MONTH_FORMAT.format(date)} ${date.getFullYear()}, ${LOG_TIME_FORMAT.format(date)}`;
}

export type DateLike = Date | string | undefined | null;

/**
 * Narrow a timestamp to a `Date` the caller can format, or `undefined`. It exists for the two things
 * the type `Date | undefined` cannot say, both of which reach the screen as visible nonsense:
 *
 * - An Invalid Date is still a `Date`, and `.toLocaleDateString()` on one renders the literal text
 *   "Invalid Date".
 * - A value that never passed through a generated response transformer — a hand-written fixture, a
 *   cache entry set directly — is still the ISO string its type calls a `Date`.
 *
 * Both degrade to `undefined` rather than to a fabricated `now`, leaving the caller its own fallback:
 * `asDate(value)?.toLocaleDateString() ?? "–"`.
 */
export function asDate(value: DateLike): Date | undefined {
	if (value == null) {
		return undefined;
	}
	const date = value instanceof Date ? value : new Date(value);
	return Number.isNaN(date.getTime()) ? undefined : date;
}

/**
 * How long ago `date` was. `now` comes from a clock that ticks, so an event that just arrived can be newer than it. Such
 * a time still reads as past.
 */
export function timeAgo(date: Date, now: number): string {
	return formatDistance(Math.min(date.getTime(), now), now, { addSuffix: true });
}

/**
 * A generated view as it looks *on the wire*: every `Date` in it, however deeply nested, is a
 * string. Type MSW fixtures with this — they are serialised JSON, which has no date type.
 */
export type Wire<T> = T extends Date
	? string
	: T extends readonly (infer Element)[]
		? Wire<Element>[]
		: T extends object
			? { [Key in keyof T]: Wire<T[Key]> }
			: T;

/**
 * The day and the time of day as the practice surfaces write them, in one home so a card, a
 * header and a timeline use the same English, day-first convention.
 *
 * - `formatDay`, "9 September": a day named in prose.
 * - `formatDate`, "9 September 2026": a day that may lie in another year, such as when something
 *   was created.
 * - `formatShortDay`, "9 Sept": a day in a row of them, where the full month would widen the row
 *   past its words.
 * - `formatDayTime`, "9 September, 2:10 pm", and `formatTime`, "2:10 pm": the moment a run
 *   happened, the hour written the English way rather than on a 24-hour clock; `formatDayTime`
 *   adds the year when it is not `today`'s.
 * - `formatWeekdayDay`, "Monday, 9 September": a day heading a list of what happened on it, with
 *   the year only when it is not `today`'s.
 * - `formatDayRange`, "3–9 September 2026": the days from one to another, both included, saying
 *   the month and the year once where the two share them.
 * - `formatZonedDayTime`, "Monday, 7 December 2026 at 09:00": when a scheduled message comes next,
 *   on the clock of the schedule's own zone and as the schedule writes its time.
 */
const DAY_FIELDS = { day: "numeric", month: "long" } as const;
const DAY_FORMAT = new Intl.DateTimeFormat(DATE_LOCALE, DAY_FIELDS);
const DATE_FORMAT = new Intl.DateTimeFormat(DATE_LOCALE, { ...DAY_FIELDS, year: "numeric" });
const WEEKDAY_FORMAT = new Intl.DateTimeFormat(DATE_LOCALE, { weekday: "long" });
const DAY_TIME_FORMAT = new Intl.DateTimeFormat(DATE_LOCALE, {
	hour: "numeric",
	minute: "2-digit",
	hourCycle: "h12",
});

export function formatDay(date: Date): string {
	return DAY_FORMAT.format(date);
}

export function formatDate(date: Date): string {
	return DATE_FORMAT.format(date);
}

/**
 * A wire calendar date (`format: date`), written as `formatDate` writes a day. The generated response
 * transformer parses one as UTC midnight, so its day is read in UTC; the local day is the one before
 * anywhere west of UTC.
 */
const UTC_DATE_FIELDS = {
	day: "numeric",
	month: "long",
	year: "numeric",
	timeZone: "UTC",
} as const;
const UTC_DATE_FORMAT = new Intl.DateTimeFormat(DATE_LOCALE, UTC_DATE_FIELDS);
const UTC_SHORT_DAY_FORMAT = new Intl.DateTimeFormat(DATE_LOCALE, {
	day: "numeric",
	month: "short",
	timeZone: "UTC",
});

export function formatCalendarDate(date: Date): string {
	return date.toLocaleDateString(DATE_LOCALE, UTC_DATE_FIELDS);
}

/** Calendar days of an actual UTC interval, without projecting its instants into local midnight. */
export function formatUtcDayRange(from: Date, to: Date): string {
	return UTC_DATE_FORMAT.formatRange(from, to);
}

export function formatUtcShortDay(date: Date): string {
	return UTC_SHORT_DAY_FORMAT.format(date);
}

const UTC_WEEKDAY_FORMAT = new Intl.DateTimeFormat(DATE_LOCALE, {
	weekday: "long",
	day: "numeric",
	month: "long",
	timeZone: "UTC",
});
const UTC_MONTH_FORMAT = new Intl.DateTimeFormat(DATE_LOCALE, {
	month: "long",
	year: "numeric",
	timeZone: "UTC",
});
const UTC_SHORT_MONTH_FORMAT = new Intl.DateTimeFormat(DATE_LOCALE, {
	month: "short",
	timeZone: "UTC",
});

/** The UTC day with its weekday, "Tuesday 10 March". */
export function formatUtcWeekday(date: Date): string {
	return UTC_WEEKDAY_FORMAT.format(date).replace(",", "");
}

export function formatUtcMonth(date: Date): string {
	return UTC_MONTH_FORMAT.format(date);
}

export function formatUtcShortMonth(date: Date): string {
	return UTC_SHORT_MONTH_FORMAT.format(date);
}

export function formatWeekdayDay(date: Date, today: Date): string {
	const day = isSameYear(date, today) ? formatDay(date) : formatDate(date);
	return `${WEEKDAY_FORMAT.format(date)}, ${day}`;
}

export function formatDayRange(from: Date, to: Date): string {
	if (isSameDay(from, to)) {
		return formatDate(to);
	}
	if (isSameMonth(from, to)) {
		return `${from.getDate()}–${formatDate(to)}`;
	}
	if (isSameYear(from, to)) {
		return `${formatDay(from)} – ${formatDate(to)}`;
	}
	return `${formatDate(from)} – ${formatDate(to)}`;
}

const SHORT_DAY_FORMAT = new Intl.DateTimeFormat(DATE_LOCALE, { day: "numeric", month: "short" });

export function formatShortDay(date: Date): string {
	return SHORT_DAY_FORMAT.format(date);
}

export function formatTime(date: Date): string {
	return DAY_TIME_FORMAT.format(date).replace(/[\u00a0\u202f]/gu, " ");
}

export function formatDayTime(date: Date, today: Date): string {
	return `${isSameYear(date, today) ? formatDay(date) : formatDate(date)}, ${formatTime(date)}`;
}

/**
 * Every IANA time zone this browser knows, with UTC first. Chromium and Node list no "UTC", and a
 * choice whose default is UTC must be able to return to it.
 */
export const TIME_ZONES: readonly string[] = [
	"UTC",
	...Intl.supportedValuesOf("timeZone").filter((zone) => zone !== "UTC"),
];

/** An IANA time zone id in words: "America/New York". */
export function timeZoneLabel(timeZone: string): string {
	return timeZone.replaceAll("_", " ");
}

/** A time zone's distance from UTC at `date`, such as "GMT-5" for New York in winter and "GMT-4" in summer. */
export function timeZoneOffset(timeZone: string, date: Date): string {
	const parts = new Intl.DateTimeFormat(DATE_LOCALE, {
		timeZone,
		timeZoneName: "shortOffset",
	}).formatToParts(date);
	return parts.find(({ type }) => type === "timeZoneName")?.value ?? "";
}

/**
 * A moment as a clock in `timeZone` shows it, such as "Monday, 7 December 2026 at 09:00": when a
 * plan step runs in the time zone of the plan.
 */
export function formatZonedDayTime(date: Date, timeZone: string): string {
	return new Intl.DateTimeFormat(DATE_LOCALE, {
		weekday: "long",
		day: "numeric",
		month: "long",
		year: "numeric",
		hour: "2-digit",
		minute: "2-digit",
		hourCycle: "h23",
		timeZone,
	}).format(date);
}

/** The browser's IANA time zone, whose midnights start a summary's days, weeks and months. */
export function browserTimeZone(): string {
	return Intl.DateTimeFormat().resolvedOptions().timeZone;
}

const MINUTE = 60;
const HOUR = 60 * MINUTE;

/**
 * A duration as a reader says it, in one format for every trace, sheet and card: "0 s", "42 s",
 * "6 min", "1 h 20 min", "2 d 3 h". Under an hour one unit is enough; above it, the next smaller
 * unit keeps the figure from rounding away most of an hour. The figure is rounded to the units it
 * is said in before the units are chosen, so it never says "60 min" or "1 h 60 min".
 */
export function durationText(seconds: number): string {
	const whole = Math.max(0, Math.round(seconds));
	if (whole < MINUTE) {
		return `${whole} s`;
	}
	const minutes = Math.round(whole / MINUTE);
	if (minutes < 60) {
		return `${minutes} min`;
	}
	if (minutes < 24 * 60) {
		const hours = Math.floor(minutes / 60);
		const rest = minutes % 60;
		return rest === 0 ? `${hours} h` : `${hours} h ${rest} min`;
	}
	const totalHours = Math.round(whole / HOUR);
	const days = Math.floor(totalHours / 24);
	const hours = totalHours % 24;
	return hours === 0 ? `${days} d` : `${days} d ${hours} h`;
}

/** The time between two moments in {@link durationText}'s words, whichever comes first. */
export function durationBetween(from: Date, to: Date): string {
	return durationText(Math.abs(to.getTime() - from.getTime()) / 1000);
}
