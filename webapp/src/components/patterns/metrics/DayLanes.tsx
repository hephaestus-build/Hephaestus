import { cn } from "cn";
import { type PointerEvent, type ReactNode, useState } from "react";

import { ChevronRightIcon } from "lucide-react";
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from "@/components/ui/collapsible";
import { FOCUS_RING } from "@/components/ui/focus";
import { Slider, SliderControl, SliderThumb, SliderTrack } from "@/components/ui/slider";

import { Hatch } from "./bar-chart";

/** The segments of a bar and their keys use the same palette. */
export type LaneTone = keyof typeof TONE;

export interface LaneBar {
	/** `null` draws a gap: the server withholds this figure, which is not zero. */
	count: number | null;
	/** Bottom to top. A partial breakdown falls back to one plain bar. */
	segments?: readonly { key: string; count: number; tone: LaneTone }[];
}

export interface DayLane {
	key: string;
	/** Name and figure, beside the bars. */
	header: ReactNode;
	/** The header without links, because on a phone it is the button that opens the reading. */
	brief: ReactNode;
	/** What the figure consists of: beside the bars, or on a phone under them after a tap. */
	reading: ReactNode;
	bars: readonly LaneBar[];
	/** Earlier counts to compare with, one for each interval, drawn as a line over each bar. */
	previous?: readonly (number | null)[];
	/** The lane that the eye finds first. */
	lead?: boolean;
	/** The id that an address can name, to open the page at this lane. */
	anchor?: string;
	/** Starts a new group under this heading. */
	group?: string;
}

/** Positions on the axis, both included. One day has the same position twice. */
export interface LaneSelection {
	from: number;
	to: number;
}

export interface DayLanesProps {
	/** Names the axis for a screen reader: "Activity by day". */
	label: string;
	lanes: readonly DayLane[];
	/**
	 * The same lanes with the texts that need the most room, usually those of the whole period. They
	 * keep each row at one height, so nothing moves while a pointer crosses the days.
	 */
	sizes: readonly Pick<DayLane, "header" | "brief" | "reading">[];
	/** One name for each interval, oldest first: "Thu 10 Dec". */
	intervals: readonly string[];
	/** Named positions on the axis, oldest first. A narrow chart names the first and the last. */
	ticks: readonly { index: number; label: string }[];
	/** Stands over the lane names, such as what a change is measured against. */
	corner?: ReactNode;
	/** Stands over the readings, and on a phone over the chart: which days they cover. */
	head?: ReactNode;
	/** The interval under the pointer or the keyboard. The owner shows its figures in each lane. */
	inspected: number | undefined;
	onInspectedChange: (index: number | undefined) => void;
	selection: LaneSelection | undefined;
	onSelectionChange: (selection: LaneSelection | undefined) => void;
	/** Every figure of one interval in words, which the slider announces. */
	describe: (index: number) => string;
}

const TONE = {
	ink: "text-chart-3/65",
	quiet: "text-chart-3/25",
	active: "text-chart-2",
	partial: "text-chart-5",
	inactive: "text-muted-foreground",
	stopped: "text-muted-foreground",
	timeout: "text-chart-1",
	retries: "text-destructive",
	success: "text-success",
	attention: "text-warning",
	failure: "text-destructive",
};

/** The look of a bar's part in small, to stand beside its count: the key is the reading itself. */
export function LaneKey({ tone }: { tone: LaneTone }) {
	return (
		<span
			aria-hidden
			data-slot="lane-key"
			className={cn("relative h-3 w-2 shrink-0 overflow-hidden rounded-xs bg-current", TONE[tone])}
		>
			<ToneHatch tone={tone} />
		</span>
	);
}

function ToneHatch({ tone }: { tone: LaneTone }) {
	return (
		(tone === "attention" || tone === "failure" || tone === "stopped") && (
			<span className="text-background">
				<Hatch />
			</span>
		)
	);
}

function Bar({ bar, scale, previous }: { bar: LaneBar; scale: number; previous?: number | null }) {
	const { count, segments = [] } = bar;
	if (count === null) {
		return null;
	}
	const whole = segments.reduce((sum, segment) => sum + segment.count, 0) === count;
	const parts = whole ? segments : [{ key: "all", count, tone: "ink" as const }];
	return (
		<>
			<div
				className="absolute inset-x-[12%] bottom-0 mx-auto flex h-(--bar) max-w-12 flex-col-reverse overflow-hidden rounded-t-xs"
				style={{ "--bar": count === 0 ? "1px" : `max(3px, ${(count / scale) * 100}%)` }}
			>
				{count === 0 && <span className="h-full bg-border" />}
				{parts.map(
					({ key, count: amount, tone }) =>
						amount > 0 && (
							<span
								key={key}
								data-slot="lane-segment"
								data-tone={tone}
								className={cn("relative min-h-px grow-(--share) basis-0 bg-current", TONE[tone])}
								style={{ "--share": (100 * amount) / count }}
							>
								<ToneHatch tone={tone} />
							</span>
						),
				)}
			</div>
			{previous != null && previous > 0 && (
				<span
					data-slot="lane-previous"
					className="absolute inset-x-[4%] bottom-(--before) mx-auto max-w-14 border-t-2 border-muted-foreground ring-1 ring-card"
					style={{ "--before": `${(previous / scale) * 100}%` }}
				/>
			)}
		</>
	);
}

function Sized({ size, children }: { size: ReactNode; children: ReactNode }) {
	return (
		<div className="grid w-full min-w-0 items-center *:col-start-1 *:row-start-1">
			<div className="invisible" inert>
				{size}
			</div>
			<div data-slot="lane-text" className="min-w-0">
				{children}
			</div>
		</div>
	);
}

/**
 * Several measures over the same days, one under the other, that answer to one pointer, one finger
 * and one keyboard position.
 *
 * **Use it** when a peak in one measure has to be followed through the others.
 * **Not for** a single series. Use `BucketBars`.
 *
 * Each lane has its own scale, so heights compare days, never lanes. The figure in the lane's header
 * says how much. Point at a day to read it, press it to select it, and drag to select a period.
 * With a keyboard, the arrow keys select a day; a second slider then moves the end of the period.
 */
export function DayLanes({
	label,
	lanes,
	sizes,
	intervals,
	ticks,
	corner,
	head,
	inspected,
	onInspectedChange,
	selection,
	onSelectionChange,
	describe,
}: DayLanesProps) {
	const [draft, setDraft] = useState<{ start: number; end: number }>();
	const last = intervals.length - 1;
	const dragged = draft && {
		from: Math.min(draft.start, draft.end),
		to: Math.max(draft.start, draft.end),
	};
	const shown = dragged ?? selection;
	const position = (index: number) => `${(index / intervals.length) * 100}%`;
	const indexAt = ({ currentTarget, clientX }: PointerEvent<HTMLElement>) => {
		const { left, width } = currentTarget.getBoundingClientRect();
		return Math.max(0, Math.min(last, Math.floor(((clientX - left) / width) * intervals.length)));
	};
	const named = inspected ?? (shown?.from === shown?.to ? shown?.from : undefined);
	// Row 1 is the head of a phone and row 2 the axis. Each lane has a row for its bars and one for the
	// reading that opens under them, after the row of a group heading.
	let row = 2;
	const placed = lanes.map((lane) => {
		const heading = lane.group === undefined ? undefined : (row += 1);
		row += 2;
		return { lane, heading, row: row - 1 };
	});
	const lastRow = row;
	return (
		<div className="@container">
			<div className="grid grid-cols-[8rem_minmax(0,1fr)] tabular-nums @4xl:grid-cols-[11rem_minmax(0,1fr)_minmax(0,22rem)]">
				<div className="col-start-1 row-start-2 flex h-8 items-center text-xs text-muted-foreground">
					{corner}
				</div>
				<div
					aria-hidden
					className="relative col-start-2 row-start-2 flex h-8 items-center justify-between text-xs text-muted-foreground"
				>
					{ticks.map(({ index, label: name }, order) => {
						const end = order === 0 || order === ticks.length - 1;
						// The day's own label takes this room, and on a phone about half of the axis.
						const distance = named === undefined ? 1 : Math.abs(named - index) / intervals.length;
						return (
							<span
								key={index}
								className={cn(
									"absolute whitespace-nowrap",
									index === last ? "right-0" : "left-(--at) ps-1",
									!end && "@max-4xl:hidden",
									distance < 0.5 && "@max-4xl:invisible",
									distance < 0.18 && "invisible",
								)}
								style={{ "--at": position(index) }}
							>
								{name}
							</span>
						);
					})}
					{named !== undefined && (
						<span
							className="absolute left-(--at) translate-x-(--shift) rounded-md bg-foreground px-1.5 py-0.5 font-medium whitespace-nowrap text-background"
							style={{
								"--at": position(named + 0.5),
								"--shift": `${-((named + 0.5) / intervals.length) * 100}%`,
							}}
						>
							{intervals[named]}
						</span>
					)}
				</div>
				<div className="col-span-full row-start-1 flex min-h-8 items-center text-xs text-muted-foreground empty:hidden @max-4xl:mb-2 @4xl:col-span-1 @4xl:col-start-3 @4xl:row-start-2 @4xl:ps-6">
					{head}
				</div>
				{placed.map(({ lane, heading, row: at }, order) => {
					const scale = Math.max(
						1e-9,
						...lane.bars.map(({ count }) => count ?? 0),
						...(lane.previous ?? []).map((count) => count ?? 0),
					);
					return (
						<div key={lane.key} className="contents">
							{heading !== undefined && (
								<h3
									className={cn(
										"col-span-full row-(--row) text-sm font-semibold",
										order > 0 && "mt-3 border-t pt-4",
									)}
									style={{ "--row": heading }}
								>
									{lane.group}
								</h3>
							)}
							<div
								className="col-start-1 row-(--row) flex min-w-0 items-center py-1.5 pe-3 @max-4xl:hidden"
								style={{ "--row": at }}
							>
								<Sized size={sizes[order]?.header}>{lane.header}</Sized>
							</div>
							<div
								aria-hidden
								id={lane.anchor}
								data-slot="lane"
								className="col-start-2 row-(--row) flex scroll-mt-32 items-end py-2"
								style={{ "--row": at }}
							>
								<div
									className={cn(
										"flex w-full",
										lane.lead === true ? "h-20 @4xl:h-24" : "h-8 @4xl:h-10",
									)}
								>
									{lane.bars.map((bar, index) => (
										<div
											key={index}
											className={cn(
												"relative h-full min-w-0 flex-1 transition-opacity duration-150",
												shown && (index < shown.from || index > shown.to) && "opacity-30",
											)}
										>
											<Bar bar={bar} scale={scale} previous={lane.previous?.[index]} />
										</div>
									))}
								</div>
							</div>
						</div>
					);
				})}
				<div
					data-slot="lanes-plot"
					className="relative z-10 col-start-2 row-(--span) cursor-crosshair touch-pan-y rounded-sm select-none has-[:focus-visible]:outline-2 has-[:focus-visible]:outline-offset-4 has-[:focus-visible]:outline-ring"
					style={{ "--span": `3 / ${lastRow + 1}` }}
					onPointerMove={(event) => {
						const index = indexAt(event);
						onInspectedChange(index);
						if (draft) {
							setDraft({ ...draft, end: index });
						}
					}}
					onPointerLeave={() => {
						if (!draft) {
							onInspectedChange(undefined);
						}
					}}
					onPointerDown={(event) => {
						if (event.button !== 0) {
							return;
						}
						event.currentTarget.setPointerCapture(event.pointerId);
						const index = indexAt(event);
						setDraft({ start: index, end: index });
					}}
					onPointerUp={(event) => {
						if (!dragged) {
							return;
						}
						const again =
							dragged.from === dragged.to &&
							selection?.from === dragged.from &&
							selection.to === dragged.to;
						onSelectionChange(again ? undefined : dragged);
						setDraft(undefined);
						if (event.pointerType !== "mouse") {
							onInspectedChange(undefined);
						}
					}}
					onPointerCancel={() => {
						setDraft(undefined);
						onInspectedChange(undefined);
					}}
				>
					{ticks.slice(0, -1).map((tick) => (
						<div
							key={tick.index}
							className="pointer-events-none absolute inset-y-0 left-(--at) w-px bg-foreground/8"
							style={{ "--at": position(tick.index) }}
						/>
					))}
					{shown && (
						<div
							data-slot="lanes-selection"
							className="pointer-events-none absolute inset-y-0 left-(--from) w-(--width) border-t-2 border-brand bg-highlight-wash mix-blend-multiply dark:mix-blend-screen"
							style={{
								"--from": position(shown.from),
								"--width": position(shown.to - shown.from + 1),
							}}
						/>
					)}
					{inspected !== undefined && (
						<div
							className="pointer-events-none absolute inset-y-0 left-(--at) w-px bg-foreground/60"
							style={{ "--at": position(inspected + 0.5) }}
						/>
					)}
					{last > 0 && (
						<div className="pointer-events-none absolute inset-0 opacity-0">
							<Slider<number>
								min={0}
								max={last}
								value={selection?.from ?? last}
								format={describe}
								onFocus={() => onInspectedChange(selection?.from ?? last)}
								onBlur={() => onInspectedChange(undefined)}
								onValueChange={(index) => {
									onInspectedChange(index);
									onSelectionChange({ from: index, to: index });
								}}
							>
								<SliderControl>
									<SliderTrack>
										<SliderThumb aria-label={label} />
									</SliderTrack>
								</SliderControl>
							</Slider>
							{selection && selection.from < last && (
								<Slider<number>
									min={selection.from}
									max={last}
									value={selection.to}
									format={(index) => intervals[index] ?? ""}
									onFocus={() => onInspectedChange(selection.to)}
									onBlur={() => onInspectedChange(undefined)}
									onValueChange={(index) => {
										onInspectedChange(index);
										onSelectionChange({ from: selection.from, to: index });
									}}
								>
									<SliderControl>
										<SliderTrack>
											<SliderThumb aria-label="End of the selected period" />
										</SliderTrack>
									</SliderControl>
								</Slider>
							)}
						</div>
					)}
				</div>
				{placed.map(({ lane, row: at }, index) => (
					<div
						key={lane.key}
						className="col-start-3 row-(--row) flex min-w-0 items-center py-1.5 ps-6 @max-4xl:hidden"
						style={{ "--row": at }}
					>
						<Sized size={sizes[index]?.reading}>{lane.reading}</Sized>
					</div>
				))}
				{placed.map(({ lane, row: at }, index) => (
					<Collapsible key={lane.key} className="contents">
						<CollapsibleTrigger
							className={cn(
								"group/lane col-start-1 row-(--row) flex min-w-0 items-center gap-1 rounded-md py-1.5 pe-2 text-start @4xl:hidden",
								FOCUS_RING,
							)}
							style={{ "--row": at }}
						>
							<ChevronRightIcon
								aria-hidden
								className="size-3.5 shrink-0 text-muted-foreground transition-transform duration-150 group-data-open/lane:rotate-90 motion-reduce:transition-none"
							/>
							<Sized size={sizes[index]?.brief}>{lane.brief}</Sized>
						</CollapsibleTrigger>
						<CollapsibleContent
							className="relative z-20 col-span-full row-(--row) bg-card @4xl:hidden"
							style={{ "--row": at + 1 }}
						>
							<div className="ps-4.5 pt-1 pb-4">{lane.reading}</div>
						</CollapsibleContent>
					</Collapsible>
				))}
			</div>
		</div>
	);
}
