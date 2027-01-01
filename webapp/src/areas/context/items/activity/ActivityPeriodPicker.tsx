import { format, isSameDay, startOfDay, startOfWeek, subMonths } from "date-fns";
import { CalendarIcon } from "lucide-react";
import { useState } from "react";

import { RangeControls } from "@/components/patterns/results/RangeControls";
import { Button } from "@/components/ui/button";
import { Calendar, CalendarMonth, CalendarNavigation } from "@/components/ui/calendar";
import { Popover, PopoverContent, PopoverTitle, PopoverTrigger } from "@/components/ui/popover";
import { useNow } from "@/lib/hooks/use-now";
import { fromDayParam, toDayParam } from "@/lib/date-range-search";

import {
	ACTIVITY_PRESET_OPTIONS,
	type ActivityPeriod,
	daysOf,
	EARLIEST_CUSTOM_DAY,
	LONGEST_PERIOD_DAYS,
	periodLabel,
} from "./activity-period";

export interface ActivityPeriodPickerProps {
	period: ActivityPeriod;
	onPeriodChange: (period: ActivityPeriod) => void;
	/** Whether the figures on the page are still the previous period's. */
	updating: boolean;
}

const ranges = [{ value: "week", label: "This week" }, ...ACTIVITY_PRESET_OPTIONS] as const;

type CustomPeriod = Extract<ActivityPeriod, { kind: "custom" }>;

/** A preset applies on press. The calendar waits for Apply so a draft cannot change the count. */
export function ActivityPeriodPicker({
	period,
	onPeriodChange,
	updating,
}: ActivityPeriodPickerProps) {
	const [open, setOpen] = useState(false);
	const today = startOfDay(useNow());
	const monday = startOfWeek(today, { weekStartsOn: 1 });
	const week =
		period.kind === "custom" && isSameDay(period.from, monday) && isSameDay(period.to, today);
	const custom = period.kind === "custom" && !week ? period : undefined;
	const selected = period.kind === "preset" ? period.preset : undefined;

	return (
		<RangeControls
			options={ranges}
			range={week ? "week" : selected}
			onRangeChange={(preset) =>
				onPeriodChange(
					preset === "week"
						? { kind: "custom", from: monday, to: today }
						: { kind: "preset", preset },
				)
			}
			updating={updating}
		>
			<Popover open={open} onOpenChange={setOpen}>
				<PopoverTrigger
					render={
						<Button
							variant={custom ? "secondary" : "outline"}
							size="sm"
							aria-label={custom ? `${periodLabel(custom)}, custom period` : undefined}
						>
							<CalendarIcon aria-hidden />
							{custom ? (
								periodLabel(custom)
							) : (
								<span>
									Custom <span className="@max-md/activity:sr-only">period</span>
								</span>
							)}
						</Button>
					}
				/>
				{/* Keep Apply on screen while the months scroll on short viewports. */}
				<PopoverContent
					align="end"
					className="max-h-(--available-height) w-auto max-w-(--available-width) gap-0 p-0"
					initialFocus="[data-slot='calendar-day'][tabindex='0']"
				>
					<PopoverTitle className="sr-only">Choose the days to count</PopoverTitle>
					<CustomRange
						initial={custom}
						onApply={(picked) => {
							onPeriodChange(picked);
							setOpen(false);
						}}
					/>
				</PopoverContent>
			</Popover>
		</RangeControls>
	);
}

/** The popover mounts this draft on open so it starts from the applied range each time. */
function CustomRange({
	initial,
	onApply,
}: {
	initial: CustomPeriod | undefined;
	onApply: (period: CustomPeriod) => void;
}) {
	const today = new Date(useNow());
	const lastMonth = subMonths(today, 1);
	const [anchor, setAnchor] = useState<string | null>(null);
	const [draft, setDraft] = useState<string[] | null>(() =>
		initial ? [toDayParam(initial.from), toDayParam(initial.to)] : null,
	);
	const from = fromDayParam(anchor ?? draft?.[0]);
	const to = anchor === null ? fromDayParam(draft?.[1]) : from;
	const picked: CustomPeriod | undefined = from && to ? { kind: "custom", from, to } : undefined;
	const tooLong = picked !== undefined && daysOf(picked) > LONGEST_PERIOD_DAYS;

	return (
		<>
			<div className="min-h-0 overflow-y-auto p-2">
				<Calendar
					mode="range"
					months={2}
					min={toDayParam(EARLIEST_CUSTOM_DAY)}
					max={toDayParam(today)}
					today={toDayParam(today)}
					defaultMonth={format(
						initial && initial.from < lastMonth ? initial.from : lastMonth,
						"yyyy-MM",
					)}
					value={draft}
					onAnchorChange={setAnchor}
					onValueChange={(next) => {
						if (Array.isArray(next)) {
							setDraft(next);
						}
					}}
				>
					<CalendarNavigation />
					<div className="flex flex-col gap-3 md:flex-row">
						<CalendarMonth />
						<CalendarMonth offset={1} />
					</div>
				</Calendar>
			</div>
			<div className="flex shrink-0 items-center justify-between gap-3 border-t p-2">
				<p className="text-xs text-muted-foreground" aria-live="polite">
					{tooLong && `Choose at most ${LONGEST_PERIOD_DAYS} days`}
					{picked && !tooLong && periodLabel(picked)}
					{!picked && "Pick the first day"}
				</p>
				<Button size="sm" disabled={!picked || tooLong} onClick={() => picked && onApply(picked)}>
					Apply
				</Button>
			</div>
		</>
	);
}
