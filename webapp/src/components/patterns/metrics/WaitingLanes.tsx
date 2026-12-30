import type { ReactElement, ReactNode } from "react";

import { cn } from "cn";
import { InlineLink } from "@/components/ui/inline-link";
import { useNow } from "@/hooks/use-now";
import { formatNumber } from "@/lib/numbers";

import { ageScale, quartiles, spokenDuration } from "./age-scale";
import { Duration } from "./Duration";
import { MarkLink } from "./MarkLink";

export interface WaitingItem {
	key: string;
	/** The item as a row would name it: "#231 Save offline routes". */
	label: string;
	/** Since when it waits. */
	since: Date;
}

export interface WaitingLane {
	key: string;
	/** The state of its items in the tool's words: "Review requested", "Draft". */
	label: string;
	icon?: ReactNode;
	items: readonly WaitingItem[];
	/** How many the lane holds, where the items are only the oldest of them. Left out, the items are all. */
	count?: number;
}

export interface WaitingLanesProps {
	lanes: readonly WaitingLane[];
	/** What the picture shows, for a reader who cannot see it. */
	label: string;
	/** What the axis measures: "Open for" until the server knows when a review was requested. */
	axisLabel?: string;
	/** Where a lane's name leads: its items, oldest first. */
	laneLink?: (lane: WaitingLane) => ReactElement | undefined;
	/** Where one item leads. */
	itemLink?: (item: WaitingItem) => ReactElement | undefined;
	/**
	 * How the oldest item of a lane is drawn, when its tool has a component for it. The component
	 * brings its own link. The default is the label as a link.
	 */
	renderItem?: (item: WaitingItem) => ReactNode;
	/** Leaves out the line of the oldest item of each lane, where the picture must stay low. */
	compact?: boolean;
	className?: string;
}

function oldestOf(lane: WaitingLane): WaitingItem | undefined {
	let oldest: WaitingItem | undefined;
	for (const item of lane.items) {
		if (oldest === undefined || item.since < oldest.since) {
			oldest = item;
		}
	}
	return oldest;
}

const WEEK_MS = 7 * 24 * 3_600_000;
/**
 * Where the classes of waiting after the first day start: 1 to 3 days, 3 to 7 days, longer. Each
 * lays one soft fill from its start to the end of the axis, so a later class is a step darker
 * and the picture says the same as the sections of a list.
 */
const BANDS = [24 * 3_600_000, 3 * 24 * 3_600_000, WEEK_MS] as const;
/** Above this many items a lane draws how dense each age is, not one dot per item. */
const DOTS_UP_TO = 60;
const SLOTS = 64;
const BINS = 32;

/**
 * What is open, by what it waits for, on an axis of how long. One dot is one item, so three old
 * items never hide behind one average. The axis is logarithmic: the difference between an hour
 * and a day matters as much as that between a week and three months.
 *
 * The oldest item of each lane stands beside it as a link, and the lane's name opens all of them:
 * that is the path for a keyboard and a screen reader, which the dots stay out of.
 */
export function WaitingLanes({
	lanes,
	label,
	axisLabel = "Open for",
	laneLink,
	itemLink,
	renderItem,
	compact = false,
	className,
}: WaitingLanesProps) {
	const now = useNow();
	const age = (item: WaitingItem) => Math.max(0, now - item.since.getTime());
	const scale = ageScale(Math.max(0, ...lanes.flatMap((lane) => lane.items.map(age))));
	return (
		<div className={cn("@container", className)}>
			<ul aria-label={label} className="space-y-3 @2xl:space-y-1">
				{lanes.map((lane) => {
					const oldest = oldestOf(lane);
					const drawn = oldest === undefined ? undefined : renderItem?.(oldest);
					const held = lane.count ?? lane.items.length;
					return (
						<li
							key={lane.key}
							className="grid items-center gap-x-4 gap-y-1 @2xl:grid-cols-[minmax(0,19rem)_minmax(0,1fr)]"
						>
							<div className="min-w-0">
								<p className="flex items-center gap-1.5 text-sm">
									{lane.icon}
									<span className="font-medium">
										<InlineLink render={held > 0 ? laneLink?.(lane) : undefined}>
											{lane.label}
										</InlineLink>
									</span>
									<span
										className={cn(
											"tabular-nums",
											held === 0 ? "text-muted-foreground" : "font-semibold",
										)}
									>
										{formatNumber(held)}
									</span>
								</p>
								{oldest !== undefined && !compact && (
									<p className="flex min-w-0 gap-1.5 text-xs text-muted-foreground">
										<span className="shrink-0 tabular-nums">
											Oldest <Duration ms={age(oldest)} />
										</span>
										{drawn === undefined ? (
											<InlineLink tone="muted" lines={1} render={itemLink?.(oldest)}>
												{oldest.label}
											</InlineLink>
										) : (
											<span className="min-w-0 truncate">{drawn}</span>
										)}
									</p>
								)}
								{oldest !== undefined && held > lane.items.length && (
									<p className="text-xs text-muted-foreground tabular-nums">
										Showing the {formatNumber(lane.items.length)} oldest
									</p>
								)}
							</div>
							<Strip lane={lane} age={age} position={scale.position} ticks={scale.ticks}>
								{itemLink}
							</Strip>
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
	lane,
	age,
	position,
	ticks,
	children: itemLink,
}: {
	lane: WaitingLane;
	age: (item: WaitingItem) => number;
	position: (ms: number) => number;
	ticks: readonly { ms: number }[];
	children: WaitingLanesProps["itemLink"];
}) {
	const dense = lane.items.length > DOTS_UP_TO;
	const typical = quartiles(lane.items.map(age));
	const taken = new Map<number, number>();
	const bins = Array.from({ length: BINS }, () => 0);
	if (dense) {
		for (const item of lane.items) {
			const bin = Math.min(BINS - 1, Math.floor(position(age(item)) * BINS));
			bins[bin] = (bins[bin] ?? 0) + 1;
		}
	}
	const peak = Math.max(1, ...bins);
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
			{dense
				? bins.map(
						(count, bin) =>
							count > 0 && (
								<span
									key={bin}
									className="absolute bottom-0 left-(--at) h-(--tall) w-(--wide) rounded-t-xs bg-chart-3"
									// A column stands at its age and is as tall as its share of the fullest column.
									style={{
										"--at": `${(bin / BINS) * 100}%`,
										"--wide": `calc(${100 / BINS}% - 1px)`,
										"--tall": `${Math.max(8, (count / peak) * 100)}%`,
									}}
								/>
							),
					)
				: [...lane.items]
						.sort((a, b) => age(a) - age(b))
						.map((item) => {
							const slot = Math.round(position(age(item)) * SLOTS);
							const level = taken.get(slot) ?? 0;
							taken.set(slot, level + 1);
							return (
								<MarkLink
									key={item.key}
									link={itemLink?.(item)}
									label={`${item.label}, ${spokenDuration(age(item))}`}
									className="absolute bottom-(--up) left-(--at) size-2.5 -translate-x-1/2 rounded-full bg-chart-3 ring-2 ring-background hover:bg-highlight"
									// A dot stands at its age, over the dots of the same age.
									style={{
										"--at": `${(slot / SLOTS) * 100 + Math.floor(level / 3) * 1.2}%`,
										"--up": `${1 + (level % 3) * 9}px`,
									}}
								/>
							);
						})}
			{typical !== undefined && lane.items.length > 1 && (
				<span
					className="absolute -bottom-1 left-(--at) h-2 w-0.5 -translate-x-1/2 bg-foreground"
					// The typical age stands at its place on the axis.
					style={{ "--at": `${position(typical.median) * 100}%` }}
				/>
			)}
		</div>
	);
}
