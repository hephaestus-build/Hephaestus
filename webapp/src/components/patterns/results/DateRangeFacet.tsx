import { format, isSameYear } from "date-fns";
import { CalendarIcon } from "lucide-react";
import { useRef, useState } from "react";

import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Calendar, CalendarMonth, CalendarNavigation } from "@/components/ui/calendar";
import {
	Popover,
	PopoverClose,
	PopoverContent,
	PopoverTitle,
	PopoverTrigger,
} from "@/components/ui/popover";
import { Separator } from "@/components/ui/separator";
import { useNow } from "@/lib/hooks/use-now";
import { type DateRange, fromDayParam, toDayParam } from "@/lib/date-range-search";

export interface DateRangeFacetProps {
	/** Name the filtered date explicitly; Recorded and Composed select different facts. */
	title: string;
	value: DateRange | undefined;
	onChange: (range: DateRange | undefined) => void;
}

/** The applied range as the facet shows it, for a pill that names the same range. */
export function dateRangeLabel(range: DateRange): string {
	if (!range.to) {
		return `From ${format(range.from, "d MMM yyyy")}`;
	}
	const start = format(range.from, isSameYear(range.from, range.to) ? "d MMM" : "d MMM yyyy");
	return `${start} – ${format(range.to, "d MMM yyyy")}`;
}

/**
 * A filter for a span of days: a button that names the filtered date and opens a calendar.
 *
 * **Use it** in a `FilterToolbar` for events that already happened. Say in `title` which date it filters, such as Recorded or Composed.
 * **Not for** a date in a form: use `DateInput`. Not for a fixed choice of periods, such as 7 or 30 days: use `RangeControls`.
 *
 * With no range, the button has a dashed edge and only its title. With one, it shows the range beside the
 * title. The arrow keys move between days, and Escape cancels a range that is half chosen.
 */
export function DateRangeFacet({ title, value, onChange }: DateRangeFacetProps) {
	const today = toDayParam(new Date(useNow()));
	const applied = value ? dateRangeLabel(value) : undefined;
	const [resumeFrom, setResumeFrom] = useState<Date>();
	const beforeAnchor = useRef<{ range: DateRange | undefined }>(undefined);
	const completed: [string, string] | null = value?.to
		? [toDayParam(value.from), toDayParam(value.to)]
		: null;

	function cancelRange() {
		const previous = beforeAnchor.current;
		beforeAnchor.current = undefined;
		if (previous) {
			onChange(previous.range);
		}
	}

	return (
		<Popover
			onOpenChange={(open, details) => {
				if (open) {
					setResumeFrom(value?.to ? undefined : value?.from);
				} else if (details.reason === "escape-key") {
					cancelRange();
				} else {
					beforeAnchor.current = undefined;
				}
			}}
		>
			<PopoverTrigger
				render={
					<Button
						variant="outline"
						className={applied === undefined ? "border-dashed font-normal" : "font-normal"}
						aria-label={applied === undefined ? title : `${title}: ${applied}`}
					>
						<CalendarIcon aria-hidden data-icon="inline-start" />
						<span className="shrink-0">{title}</span>
						{applied !== undefined && (
							<>
								{" "}
								<Separator
									decorative
									orientation="vertical"
									className="data-[orientation=vertical]:h-4 data-[orientation=vertical]:self-center"
								/>
								<Badge
									variant="secondary"
									className="h-auto min-h-5 min-w-0 shrink whitespace-normal"
								>
									<span className="leading-4">{applied}</span>
								</Badge>
							</>
						)}
					</Button>
				}
			/>
			<PopoverContent
				className="max-h-(--available-height) w-auto gap-0 p-0"
				align="start"
				initialFocus="[data-slot='calendar-day'][tabindex='0']"
			>
				<PopoverTitle className="sr-only">Choose a {title.toLowerCase()} date range</PopoverTitle>
				<div className="min-h-0 overflow-y-auto overscroll-contain p-2">
					<Calendar
						today={today}
						// This facet filters events that already happened.
						max={today}
						defaultMonth={value ? format(value.from, "yyyy-MM") : undefined}
						// SDK anchors only exist while a grid is open. A start from the URL needs one more pick.
						mode={resumeFrom ? "single" : "range"}
						deselectable={resumeFrom !== undefined}
						value={resumeFrom ? toDayParam(resumeFrom) : completed}
						onAnchorChange={(day, details) => {
							if (details.reason === "escape-key") {
								cancelRange();
								return;
							}
							// The anchor clears without Escape only when a pick completes the range, including
							// the same day twice, where the value doesn't change and `onValueChange` stays quiet.
							if (day === null) {
								beforeAnchor.current = undefined;
								return;
							}
							const from = fromDayParam(day);
							if (from) {
								beforeAnchor.current = { range: value };
								onChange({ from, to: from });
							}
						}}
						onValueChange={(next) => {
							if (resumeFrom && !Array.isArray(next)) {
								const end = next === null ? resumeFrom : fromDayParam(next);
								if (end) {
									setResumeFrom(undefined);
									onChange(
										end < resumeFrom
											? { from: end, to: resumeFrom }
											: { from: resumeFrom, to: end },
									);
								}
							} else if (Array.isArray(next)) {
								const from = fromDayParam(next[0]);
								const to = fromDayParam(next[1]);
								if (from && to) {
									beforeAnchor.current = undefined;
									onChange({ from, to });
								}
							}
						}}
					>
						<CalendarNavigation />
						<CalendarMonth />
					</Calendar>
				</div>
				{/* Picking another range replaces this one. Clear dates removes it. */}
				{applied !== undefined && (
					<div className="flex shrink-0 justify-end border-t p-2">
						<PopoverClose
							render={<Button variant="ghost" size="sm" />}
							onClick={() => onChange(undefined)}
						>
							Clear dates
						</PopoverClose>
					</div>
				)}
			</PopoverContent>
		</Popover>
	);
}
