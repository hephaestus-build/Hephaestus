import type { OwnMilestone } from "@/api/types.gen";
import { count } from "@/components/practice-vocabulary/feedback-text";
import { DATE_LOCALE, formatZonedDayTime } from "@/lib/dates";

import { dateText } from "./own-plan";

export interface PlanDateRange {
	start: string;
	end: string;
}

export function planCalendarDay(date: Date, timeZone: string): string {
	const parts = new Intl.DateTimeFormat(DATE_LOCALE, {
		timeZone,
		year: "numeric",
		month: "2-digit",
		day: "2-digit",
	}).formatToParts(date);
	return ["year", "month", "day"]
		.map((type) => parts.find((part) => part.type === type)?.value)
		.join("-");
}

export function PlanMilestoneDates({
	milestone,
	range,
	today,
	timeZone,
}: {
	milestone: Pick<OwnMilestone, "planDate" | "date" | "doneAt" | "daysLater">;
	range?: PlanDateRange;
	today: Date;
	timeZone: string;
}) {
	const { planDate, date, daysLater, doneAt } = milestone;
	const todayDate = planCalendarDay(today, timeZone);
	const doneDate = doneAt === undefined ? undefined : planCalendarDay(doneAt, timeZone);
	return (
		<div className="space-y-2">
			{range !== undefined && range.start < range.end && (
				<MilestoneDateLine
					range={range}
					original={planDate}
					personal={date}
					done={doneDate}
					today={todayDate}
				/>
			)}
			<dl className="flex flex-wrap gap-x-6 gap-y-1 text-xs tabular-nums">
				<div>
					<dt className="text-muted-foreground">Plan date</dt>
					<dd>{dateText(planDate)}</dd>
				</div>
				<div>
					<dt className="text-muted-foreground">Your date</dt>
					<dd>
						{dateText(date)}
						{daysLater > 0 && ` · ${count(daysLater, "day", "days")} later`}
					</dd>
				</div>
				{doneAt !== undefined && (
					<div>
						<dt className="text-muted-foreground">Marked done</dt>
						<dd>{formatZonedDayTime(doneAt, timeZone)}</dd>
					</div>
				)}
			</dl>
		</div>
	);
}

function MilestoneDateLine({
	range,
	original,
	personal,
	done,
	today,
}: {
	range: PlanDateRange;
	original: string;
	personal: string;
	done?: string;
	today: string;
}) {
	const start = Date.parse(range.start);
	const span = Date.parse(range.end) - start;
	const offset = (date: string) => (100 * (Date.parse(date) - start)) / span;
	const showsToday = today >= range.start && today <= range.end;
	return (
		<div className="space-y-1 text-xs text-muted-foreground">
			<div aria-hidden className="relative mx-1 flex h-4 items-center">
				<div className="h-px w-full bg-border" />
				{showsToday && (
					<div
						className="absolute inset-y-0 start-(--at) border-s border-dashed border-muted-foreground"
						style={{ "--at": `${offset(today)}%` }}
					/>
				)}
				{original !== personal && (
					<div
						className="absolute start-(--at) h-0.5 w-(--range) bg-brand/50"
						style={{
							"--at": `${offset(original)}%`,
							"--range": `${offset(personal) - offset(original)}%`,
						}}
					/>
				)}
				<span
					className="absolute start-(--at) size-3 -translate-x-1/2 rounded-full border border-foreground bg-background rtl:translate-x-1/2"
					style={{ "--at": `${offset(original)}%` }}
				/>
				<span
					className="absolute start-(--at) size-1.5 -translate-x-1/2 rounded-full bg-brand rtl:translate-x-1/2"
					style={{ "--at": `${offset(personal)}%` }}
				/>
				{done !== undefined && (
					<span
						className="absolute start-(--at) top-0 h-1 w-2 -translate-x-1/2 border-t-2 border-success rtl:translate-x-1/2"
						style={{ "--at": `${offset(done)}%` }}
					/>
				)}
			</div>
			<div className="grid grid-cols-3 gap-x-1 tabular-nums">
				<span>{dateText(range.start)}</span>
				{showsToday && <span className="text-center">Today · {dateText(today)}</span>}
				<span className="col-start-3 text-end">{dateText(range.end)}</span>
			</div>
		</div>
	);
}
