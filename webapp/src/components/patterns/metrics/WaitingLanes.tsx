import type { ReactElement, ReactNode } from "react";

import { cn } from "cn";
import { InlineLink } from "@/components/ui/inline-link";
import { useNow } from "@/lib/hooks/use-now";
import { formatNumber } from "@/lib/numbers";

import { ageScale, spokenDuration } from "./age-scale";
import { Duration } from "./Duration";

export interface WaitingLane {
	key: string;
	/** The state of its items in the tool's words: "Review requested", "Draft". */
	label: string;
	icon?: ReactNode;
	/** How many the lane holds. */
	count: number;
	/** When the oldest of them was opened. Left out, the lane has no mark on the axis. */
	oldest?: Date;
}

export interface WaitingLanesProps {
	lanes: readonly WaitingLane[];
	/** What the picture shows, for a reader who cannot see it. */
	label: string;
	/** What the axis measures: "Open for" until the server knows when a review was requested. */
	axisLabel?: string;
	/** Where a lane's name leads: its items, oldest first. */
	laneLink?: (lane: WaitingLane) => ReactElement | undefined;
	/** Leaves out the line of the oldest item of each lane, where the picture must stay low. */
	compact?: boolean;
	className?: string;
}

const WEEK_MS = 7 * 24 * 3_600_000;
/**
 * Where the classes of waiting after the first day start: 1 to 3 days, 3 to 7 days, longer. Each
 * lays one soft fill from its start to the end of the axis, so a later class is a step darker
 * and the picture says the same as the sections of a list.
 */
const BANDS = [24 * 3_600_000, 3 * 24 * 3_600_000, WEEK_MS] as const;

/**
 * What is open, by what it waits for, on an axis of how long.
 *
 * **Use it** for open work in a few states, such as pull requests that wait for a review, to show where the oldest item of each state stands.
 * **Not for** a history of finished work: use `ActivityCalendar` or `BucketBars`. Not for each item with its own mark: use a list sorted by age.
 *
 * A lane has its count and one mark: the age of its oldest item. The axis is logarithmic, because the
 * difference between an hour and a day matters as much as that between a week and three months. The
 * name of a lane opens its items. That is the path for a keyboard and a screen reader, and the marks
 * stay out of it. With `compact`, a lane is one line.
 */
export function WaitingLanes({
	lanes,
	label,
	axisLabel = "Open for",
	laneLink,
	compact = false,
	className,
}: WaitingLanesProps) {
	const now = useNow();
	const age = (oldest: Date) => Math.max(0, now - oldest.getTime());
	const ages = lanes.map((lane) => (lane.oldest === undefined ? undefined : age(lane.oldest)));
	const scale = ageScale(Math.max(0, ...ages.map((ms) => ms ?? 0)));
	return (
		<div className={cn("@container", className)}>
			<ul aria-label={label} className="space-y-3 @2xl:space-y-1">
				{lanes.map((lane, index) => {
					const oldest = ages[index];
					return (
						<li
							key={lane.key}
							className="grid items-center gap-x-4 gap-y-1 @2xl:grid-cols-[minmax(0,19rem)_minmax(0,1fr)]"
						>
							<div className="min-w-0">
								<p className="flex items-center gap-1.5 text-sm">
									{lane.icon}
									<span className="font-medium">
										<InlineLink render={lane.count > 0 ? laneLink?.(lane) : undefined}>
											{lane.label}
										</InlineLink>
									</span>
									<span
										className={cn(
											"tabular-nums",
											lane.count === 0 ? "text-muted-foreground" : "font-semibold",
										)}
									>
										{formatNumber(lane.count)}
									</span>
								</p>
								{oldest !== undefined && !compact && (
									<p className="text-xs text-muted-foreground tabular-nums">
										Oldest <Duration ms={oldest} />
									</p>
								)}
							</div>
							<Strip oldest={oldest} position={scale.position} ticks={scale.ticks} />
						</li>
					);
				})}
				<li
					aria-hidden
					className="grid gap-x-4 text-xs text-muted-foreground @2xl:grid-cols-[minmax(0,19rem)_minmax(0,1fr)]"
				>
					<span className="@2xl:text-end">{axisLabel}</span>
					<div className="relative h-4">
						{scale.ticks.map((tick) => (
							<span
								key={tick.ms}
								className={cn(
									"absolute left-(--at) whitespace-nowrap tabular-nums",
									// The name of the mark at the end of the axis ends with the axis and stays inside it.
									scale.position(tick.ms) > 0.95 ? "-translate-x-full" : "-translate-x-1/2",
								)}
								// A mark of the axis stands at its age.
								style={{ "--at": `${scale.position(tick.ms) * 100}%` }}
							>
								{tick.label}
							</span>
						))}
					</div>
				</li>
			</ul>
		</div>
	);
}

function Strip({
	oldest,
	position,
	ticks,
}: {
	oldest: number | undefined;
	position: (ms: number) => number;
	ticks: readonly { ms: number }[];
}) {
	return (
		<div aria-hidden className="relative h-9 border-b border-border">
			{BANDS.map(
				(from) =>
					position(from) < 1 && (
						<span
							key={from}
							className="absolute inset-y-0 right-0 left-(--at) bg-muted/50"
							// A class of waiting starts at its age and reaches to the end of the axis.
							style={{ "--at": `${position(from) * 100}%` }}
						/>
					),
			)}
			{ticks.map((tick) => (
				<span
					key={tick.ms}
					className="absolute inset-y-0 left-(--at) w-px bg-border"
					// A mark of the axis stands at its age.
					style={{ "--at": `${position(tick.ms) * 100}%` }}
				/>
			))}
			{oldest !== undefined && (
				<span
					title={`Oldest: ${spokenDuration(oldest)}`}
					className="absolute bottom-px left-(--at) size-2.5 -translate-x-1/2 rounded-full bg-chart-3 ring-2 ring-background"
					// The mark stands at the age of the oldest item.
					style={{ "--at": `${position(oldest) * 100}%` }}
				/>
			)}
		</div>
	);
}
