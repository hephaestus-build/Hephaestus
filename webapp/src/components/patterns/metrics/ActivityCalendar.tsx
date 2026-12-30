import { millisecondsInDay, millisecondsInWeek } from "date-fns/constants";
import type { ReactElement } from "react";

import { cn } from "cn";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { InlineLink } from "@/components/ui/inline-link";
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import { formatUtcDayRange, formatUtcShortDay, formatUtcShortMonth } from "@/lib/dates";
import { formatNumber } from "@/lib/numbers";

import { MarkLink } from "./MarkLink";
import type { DateSpan } from "./time-buckets";

export interface CalendarDay {
	/** The start of the UTC day. */
	day: Date;
	count: number;
}

export interface CalendarMark {
	key: string;
	/** The UTC day it happened on. */
	day: Date;
	/** What it is: "v0.95.0". */
	label: string;
}

export interface ActivityCalendarProps {
	/** The days with a count. A day that is left out counts zero. */
	days: readonly CalendarDay[];
	/** The time the calendar covers. Days outside it are not drawn. */
	span: DateSpan;
	/** What a day counts: `{ one: "contribution", many: "contributions" }`. */
	noun: { one: string; many: string };
	/** Events that stand over their week, such as releases. */
	marks?: readonly CalendarMark[];
	/** What a mark is, in the plural: "releases". */
	markNoun?: { one: string; many: string };
	/** Where a week leads: the items of that week. Takes the Monday the week starts on. */
	weekLink?: (weekStart: Date) => ReactElement | undefined;
	className?: string;
}

const NO_MARKS: readonly CalendarMark[] = [];
const RELEASE = { one: "release", many: "releases" };

function weekLabel(week: number): string {
	return formatUtcDayRange(new Date(week), new Date(week + millisecondsInWeek - 1));
}

const LEVELS = [
	"bg-muted",
	"bg-chart-3/25",
	"bg-chart-3/45",
	"bg-chart-3/70",
	"bg-chart-3",
] as const;
const WEEKDAYS = ["Mon", "", "Wed", "", "Fri", "", ""] as const;
/** A narrow surface has room for this many weeks at a size a finger and an eye can tell apart. */
const NARROW_WEEKS = 26;
const WIDE_ONLY = "hidden @2xl:block";
const GRID = "grid grid-cols-(--recent) gap-0.5 @2xl:grid-cols-(--weeks)";
const AT = "col-start-(--recent-week) @2xl:col-start-(--week)";

/** The Monday, in UTC, of the week a moment falls in. */
function weekStartOf(time: number): number {
	const day = new Date(time);
	const sinceMonday = (day.getUTCDay() + 6) % 7;
	return Date.UTC(day.getUTCFullYear(), day.getUTCMonth(), day.getUTCDate() - sinceMonday);
}

/**
 * A span of up to a year as weeks across and weekdays down: when a place is busy, when it rests,
 * and what happened around a release. The five steps are quartiles of the days that have a count,
 * so one extraordinary day does not turn every other day pale.
 *
 * Use it for a place or for the reader's own work. Days of another person read as a record of
 * their working hours.
 *
 * A week is the unit that opens: every cell of a week leads to that week's items. The same weeks
 * are a table under the picture, which is the path for a keyboard and a screen reader. A narrow
 * surface draws the latest 26 weeks and says so; the table keeps them all.
 */
export function ActivityCalendar({
	days,
	span,
	noun,
	marks = NO_MARKS,
	markNoun = RELEASE,
	weekLink,
	className,
}: ActivityCalendarProps) {
	const counts = new Map(days.map(({ day, count }) => [day.getTime(), count]));
	const first = weekStartOf(span.from.getTime());
	const last = weekStartOf(span.to.getTime() - 1);
	const weeks = Array.from(
		{ length: Math.round((last - first) / millisecondsInWeek) + 1 },
		(_, index) => first + index * millisecondsInWeek,
	);
	const counted = [...counts.values()].filter((count) => count > 0).sort((a, b) => a - b);
	const bound = (share: number) => counted[Math.floor((counted.length - 1) * share)] ?? 0;
	const bounds = [bound(0.25), bound(0.5), bound(0.75)];
	const levelOf = (count: number) =>
		count <= 0 ? 0 : 1 + bounds.filter((threshold) => count > threshold).length;
	const inSpan = (time: number) =>
		time >= span.from.getTime() - millisecondsInDay + 1 && time < span.to.getTime();
	const weekTotal = (week: number) => {
		let total = 0;
		for (let weekday = 0; weekday < 7; weekday += 1) {
			const time = week + weekday * millisecondsInDay;
			total += inSpan(time) ? (counts.get(time) ?? 0) : 0;
		}
		return total;
	};
	const marksOf = (week: number) =>
		marks.filter(({ day }) => day.getTime() >= week && day.getTime() < week + millisecondsInWeek);
	const words = (count: number) => `${formatNumber(count)} ${count === 1 ? noun.one : noun.many}`;
	// The facts under the picture, counted over the weeks that the picture draws and no other.
	const factsOf = (drawn: readonly number[]) => {
		let busiest: number | undefined;
		for (const week of drawn) {
			if (busiest === undefined || weekTotal(week) > weekTotal(busiest)) {
				busiest = week;
			}
		}
		const totalDays = drawn
			.flatMap((week) =>
				Array.from({ length: 7 }, (_, weekday) => week + weekday * millisecondsInDay),
			)
			.filter(inSpan);
		const activeDays = totalDays.filter((time) => (counts.get(time) ?? 0) > 0).length;
		return (
			<>
				Active on {formatNumber(activeDays)} of {formatNumber(totalDays.length)} days
				{busiest !== undefined && weekTotal(busiest) > 0 && (
					<>
						{" · "}busiest week {weekLabel(busiest)} with {words(weekTotal(busiest))}
					</>
				)}
				{" · "}UTC days
			</>
		);
	};
	// On a narrow surface the weeks before this one are not drawn.
	const cut = Math.max(0, weeks.length - NARROW_WEEKS);
	const columns = {
		"--weeks": `repeat(${weeks.length}, minmax(0, 1fr))`,
		"--recent": `repeat(${weeks.length - cut}, minmax(0, 1fr))`,
	};
	return (
		<figure className={cn("@container space-y-3", className)}>
			<div className="flex gap-2">
				{/* Out of the flow, so the cells alone give the picture its height. */}
				<div aria-hidden className="relative w-7 shrink-0 text-xs text-muted-foreground">
					<div className="absolute inset-0 grid grid-rows-7 gap-0.5 pt-9">
						{WEEKDAYS.map((weekday, index) => (
							<span key={index} className="flex min-h-0 items-center leading-none">
								{weekday}
							</span>
						))}
					</div>
				</div>
				{/* The widest a cell gets is 16 px: past it the year is air, not a picture. */}
				<div
					className="max-w-(--widest) min-w-0 flex-1 space-y-1"
					style={{ "--widest": `${weeks.length * 18}px` }}
				>
					<div
						aria-hidden
						className={cn(GRID, "h-4 text-xs text-muted-foreground")}
						style={columns}
					>
						{weeks.map((week, index) => {
							const month = new Date(week + 6 * millisecondsInDay).getUTCMonth();
							const before =
								index === 0 ? undefined : new Date(week - millisecondsInDay).getUTCMonth();
							// A month is named over the first week that lies in it, and not in the last two
							// columns, where the name would leave the picture.
							return month !== before &&
								index < weeks.length - 2 &&
								(index > 0 || new Date(week).getUTCDate() <= 7) ? (
								<span
									key={week}
									className={cn(AT, "whitespace-nowrap", index < cut && WIDE_ONLY)}
									style={{ "--week": index + 1, "--recent-week": Math.max(1, index + 1 - cut) }}
								>
									{formatUtcShortMonth(new Date(week + 6 * millisecondsInDay))}
								</span>
							) : null;
						})}
					</div>
					<div aria-hidden className={cn(GRID, "h-3 items-end")} style={columns}>
						{weeks.map((week, index) => {
							const here = marksOf(week);
							return here.length === 0 ? null : (
								<span
									key={week}
									title={
										here.length === 1
											? here[0]?.label
											: `${formatNumber(here.length)} ${markNoun.many}: ${here.map(({ label }) => label).join(", ")}`
									}
									className={cn(
										AT,
										"mx-auto size-1.5 rotate-45 bg-foreground",
										index < cut && WIDE_ONLY,
									)}
									style={{ "--week": index + 1, "--recent-week": Math.max(1, index + 1 - cut) }}
								/>
							);
						})}
					</div>
					<div aria-hidden className={cn(GRID, "grid-flow-col grid-rows-7")} style={columns}>
						{weeks.flatMap((week, index) =>
							Array.from({ length: 7 }, (_, weekday) => {
								const time = week + weekday * millisecondsInDay;
								if (!inSpan(time)) {
									return (
										<span key={time} className={cn("aspect-square", index < cut && WIDE_ONLY)} />
									);
								}
								const count = counts.get(time) ?? 0;
								return (
									<MarkLink
										key={time}
										link={weekTotal(week) > 0 ? weekLink?.(new Date(week)) : undefined}
										label={`${formatUtcShortDay(new Date(time))}: ${words(count)}`}
										className={cn(
											"aspect-square rounded-xs hover:outline hover:outline-1 hover:outline-foreground",
											index < cut ? WIDE_ONLY : "block",
											LEVELS[levelOf(count)],
										)}
									/>
								);
							}),
						)}
					</div>
				</div>
			</div>
			<figcaption className="flex flex-wrap items-center justify-between gap-x-6 gap-y-2 text-xs text-muted-foreground">
				<span className={cut > 0 ? "hidden @2xl:inline" : undefined}>{factsOf(weeks)}</span>
				{cut > 0 && (
					<span className="@2xl:hidden">
						The latest {formatNumber(NARROW_WEEKS)} weeks · {factsOf(weeks.slice(cut))}
					</span>
				)}
				<span aria-hidden className="flex items-center gap-1">
					Less
					{LEVELS.map((level) => (
						<span key={level} className={cn("size-2.5 rounded-xs", level)} />
					))}
					More
					{marks.length > 0 && (
						<>
							<span className="ms-3 size-1.5 rotate-45 bg-foreground" />
							<span className="ms-1">{capitalised(markNoun.one)}</span>
						</>
					)}
				</span>
			</figcaption>
			<Collapsible>
				<CollapsibleSummary>Show weeks as table</CollapsibleSummary>
				<CollapsibleContent className="pt-2">
					<Table bordered aria-label={`${capitalised(noun.many)} by week`}>
						<TableHeader>
							<TableRow variant="static">
								<TableHead>Week (UTC)</TableHead>
								<TableHead numeric>{capitalised(noun.many)}</TableHead>
								{marks.length > 0 && <TableHead>{capitalised(markNoun.many)}</TableHead>}
							</TableRow>
						</TableHeader>
						<TableBody>
							{[...weeks]
								.reverse()
								.filter((week) => weekTotal(week) > 0 || marksOf(week).length > 0)
								.map((week) => (
									<TableRow key={week} variant="static">
										<TableCell>
											<InlineLink
												render={weekTotal(week) > 0 ? weekLink?.(new Date(week)) : undefined}
											>
												{weekLabel(week)}
											</InlineLink>
										</TableCell>
										<TableCell numeric>{formatNumber(weekTotal(week))}</TableCell>
										{marks.length > 0 && (
											<TableCell>
												{marksOf(week)
													.map(({ label }) => label)
													.join(", ")}
											</TableCell>
										)}
									</TableRow>
								))}
						</TableBody>
					</Table>
				</CollapsibleContent>
			</Collapsible>
		</figure>
	);
}

function capitalised(word: string): string {
	return word.charAt(0).toUpperCase() + word.slice(1);
}
