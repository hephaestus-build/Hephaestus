import {
	CalendarDay,
	CalendarGrid,
	CalendarHeading,
	CalendarNext,
	CalendarPrevious,
	CalendarWeekday,
	CalendarWeekdays,
	CalendarWeeks,
} from "@ui-sdk/react/calendar";
import { ChevronLeftIcon, ChevronRightIcon } from "lucide-react";

import { cn } from "cn";
import { buttonVariants } from "@/components/ui/button";

// The accessible name puts the visible day number before the month, as elsewhere in the app.
const calendarDefaults = { locale: "en-GB", weekStartsOn: 0, showOutsideDays: true };
const calendarStepClassName = cn(
	buttonVariants({ variant: "ghost", size: "icon-sm" }),
	"data-[disabled]:opacity-50",
);

function CalendarNavigation() {
	return (
		<div className="flex items-center justify-between gap-2">
			<CalendarPrevious className={calendarStepClassName}>
				<ChevronLeftIcon aria-hidden className="rtl:rotate-180" />
			</CalendarPrevious>
			<CalendarHeading className="text-center text-sm font-medium" />
			<CalendarNext className={calendarStepClassName}>
				<ChevronRightIcon aria-hidden className="rtl:rotate-180" />
			</CalendarNext>
		</div>
	);
}

function CalendarMonth({ offset }: { offset?: number }) {
	return (
		<CalendarGrid offset={offset} className="table-fixed border-separate border-spacing-y-1">
			<CalendarWeekdays>
				{(index) => (
					<CalendarWeekday index={index} className="text-xs font-normal text-muted-foreground" />
				)}
			</CalendarWeekdays>
			<CalendarWeeks>
				{({ date }) => (
					<CalendarDay
						value={date}
						className="h-8 w-8 cursor-pointer rounded-md text-center text-sm tabular-nums select-none hover:bg-muted focus-visible:relative focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-ring data-[disabled]:cursor-default data-[disabled]:opacity-50 data-[outside]:text-muted-foreground data-[preview]:bg-muted data-[range-end]:rounded-s-none data-[range-middle]:rounded-none data-[range-start]:rounded-e-none data-[range-start]:data-[range-end]:rounded-md data-[selected]:bg-primary data-[selected]:text-primary-foreground data-[selected]:data-[range-middle]:bg-muted data-[selected]:data-[range-middle]:text-foreground data-[today]:font-semibold data-[today]:underline"
					/>
				)}
			</CalendarWeeks>
		</CalendarGrid>
	);
}

export { Calendar } from "@ui-sdk/react/calendar";
export { calendarDefaults, CalendarMonth, CalendarNavigation };
