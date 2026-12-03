import { format } from "date-fns";
import { CalendarIcon } from "lucide-react";
import { useRef, useState } from "react";

import { useNow } from "@/components/common/use-now";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import {
	Calendar,
	calendarDefaults,
	CalendarMonth,
	CalendarNavigation,
} from "@/components/ui/calendar";
import {
	Popover,
	PopoverClose,
	PopoverContent,
	PopoverTitle,
	PopoverTrigger,
} from "@/components/ui/popover";
import { Separator } from "@/components/ui/separator";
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
	// Day before month, as every other date in the app.
	return `${format(range.from, "d MMM")} – ${format(range.to, "d MMM yyyy")}`;
}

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
						size="sm"
						className="h-8 border-dashed font-normal"
						aria-label={applied === undefined ? title : `${title}: ${applied}`}
					>
						<CalendarIcon aria-hidden />
						{title}
						{applied !== undefined && (
							<>
								{" "}
								<Separator
									orientation="vertical"
									className="mx-0.5 data-[orientation=vertical]:h-4"
								/>
								<Badge variant="secondary" size="xs">
									{applied}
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
				<div className="min-h-0 overflow-y-auto p-2">
					<Calendar
						{...calendarDefaults}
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
				{/* Picking another range replaces this one. Clear selection removes it. */}
				{applied !== undefined && (
					<>
						<Separator />
						<PopoverClose
							render={
								<Button
									variant="ghost"
									size="sm"
									className="h-8 w-full shrink-0 rounded-t-none font-normal"
								/>
							}
							onClick={() => onChange(undefined)}
						>
							Clear selection
						</PopoverClose>
					</>
				)}
			</PopoverContent>
		</Popover>
	);
}
