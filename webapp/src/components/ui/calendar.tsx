import {
	Calendar as CalendarPrimitive,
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
import type { ComponentProps } from "react";
import { buttonVariants } from "@/components/ui/button";

// The accessible name puts the visible day number before the month, as elsewhere in the app.
const calendarDefaults = { locale: "en-GB", weekStartsOn: 0, showOutsideDays: true };
const calendarStepClassName = cn(
	buttonVariants({ variant: "ghost", size: "icon-sm" }),
	"data-[disabled]:opacity-50",
);

/**
 * Shows the active month between Previous month and Next month. The date limits also restrict navigation.
 */
function CalendarNavigation() {
	return (
		<div className="flex items-center justify-between gap-2">
			<CalendarPrevious className={calendarStepClassName}>
				<ChevronLeftIcon aria-hidden className="rtl:rotate-180" />
			</CalendarPrevious>
			<CalendarHeading className="text-center text-sm font-semibold" />
			<CalendarNext className={calendarStepClassName}>
				<ChevronRightIcon aria-hidden className="rtl:rotate-180" />
			</CalendarNext>
		</div>
	);
}

/**
 * Shows the month grid. Set offset to 1 for the second month in a two-month calendar.
 */
function CalendarMonth({ offset }: { offset?: number }) {
	return (
		<CalendarGrid
			offset={offset}
			className="w-63 max-w-full table-fixed border-separate border-spacing-y-0.5"
		>
			<CalendarWeekdays>
				{(index) => (
					<CalendarWeekday
						index={index}
						className="h-7 text-xs font-medium text-muted-foreground"
					/>
				)}
			</CalendarWeekdays>
			<CalendarWeeks>
				{({ date }) => (
					<CalendarDay
						value={date}
						className="relative h-9 min-w-6 cursor-pointer rounded-md text-center text-sm tabular-nums select-none not-data-disabled:not-data-selected:hover:bg-muted focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-ring data-[disabled]:cursor-default data-[disabled]:text-muted-foreground data-[outside]:text-xs data-[outside]:text-muted-foreground data-[preview]:bg-warm data-[preview]:text-warm-foreground data-[range-end]:rounded-s-none data-[range-middle]:rounded-none data-[range-start]:rounded-e-none data-[range-start]:data-[range-end]:rounded-md data-[selected]:bg-primary data-[selected]:text-primary-foreground data-[selected]:focus-visible:outline-primary-foreground data-[selected]:data-[range-middle]:bg-warm data-[selected]:data-[range-middle]:text-warm-foreground data-[selected]:data-[range-middle]:focus-visible:outline-ring data-[today]:font-semibold data-[today]:after:absolute data-[today]:after:inset-x-0 data-[today]:after:bottom-1 data-[today]:after:mx-auto data-[today]:after:size-1 data-[today]:after:rounded-full data-[today]:after:bg-current data-[unavailable]:line-through"
					/>
				)}
			</CalendarWeeks>
		</CalendarGrid>
	);
}

/**
 * **Use it** to pick a day or a range while comparing weekdays and nearby dates.
 * **Not for** typing a date you already know. Use DateInput.
 *
 * Place CalendarNavigation above CalendarMonth. The week starts on Sunday and dates use British English by default. In range mode, Escape cancels the first pick. Use `unavailable` for dates
 * that a keyboard user can inspect but cannot select.
 *
 * [APG date grid](https://www.w3.org/WAI/ARIA/apg/patterns/dialog-modal/examples/datepicker-dialog/) · [UI SDK](https://ui-sdk.dev/docs/react/components/calendar)
 */
function Calendar(props: ComponentProps<typeof CalendarPrimitive>) {
	return <CalendarPrimitive {...calendarDefaults} {...props} />;
}
export { Calendar, CalendarMonth, CalendarNavigation, calendarDefaults };
