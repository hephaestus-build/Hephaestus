import {
	Waterfall as Root,
	WaterfallAxis,
	WaterfallHeaderRow,
	WaterfallColumnHeader,
	WaterfallTick,
	WaterfallCell,
	WaterfallBar,
	WaterfallIndicator,
	WaterfallRow,
	WaterfallRowHeader,
	type WaterfallDataItem,
} from "@ui-sdk/react/waterfall";
import { cn } from "cn";
import { ChevronRightIcon } from "lucide-react";
import { Fragment, type ComponentProps, type ReactNode } from "react";

import { partClass } from "@/components/ui/part-class";

const milliseconds = {
	style: "unit",
	unit: "millisecond",
	unitDisplay: "narrow",
	maximumFractionDigits: 3,
} satisfies Intl.NumberFormatOptions;

const columns =
	"grid grid-cols-[44%_minmax(0,1fr)_26%] @sm/waterfall:grid-cols-[30%_minmax(0,1fr)_6rem]";

/** A span of UI SDK's waterfall, with what its row shows beside the name and how its bar reads. */
export type WaterfallSpan = Omit<WaterfallDataItem, "children"> & {
	children?: WaterfallSpan[];
	/** A mark of the span's state, before its name. Decorative: the name or the note says the state. */
	icon?: ReactNode;
	/** A short fact after the name. */
	note?: ReactNode;
	/** The color of the bar. A state color needs the icon or the note beside it. */
	tone?: "default" | "success" | "warning" | "destructive";
	/** The span still runs. Its bar pulses, and it ends where the range ends. */
	open?: boolean;
	/** The span has no time yet. Its row has no bar and no duration. */
	pending?: boolean;
	/** The intervals of the span that count as work, on the clock of the spans. The rest of the bar is lighter. */
	segments?: readonly { start: number; duration: number }[];
};
export type WaterfallData = WaterfallSpan[];

const TONE = {
	default: "bg-muted-foreground",
	success: "bg-success",
	warning: "bg-warning",
	destructive: "bg-destructive",
} as const;
const TONE_BEFORE = {
	default: "before:bg-muted-foreground",
	success: "before:bg-success",
	warning: "before:bg-warning",
	destructive: "before:bg-destructive",
} as const;

/** What a screen reader hears for a bar. A span without a time, or without an end, claims none. */
function barLabel(item: WaterfallSpan, { start, duration }: { start: string; duration: string }) {
	if (item.pending === true) {
		return "Not started";
	}
	return item.open === true
		? `Started at ${start}, still running after ${duration}`
		: `Starts at ${start}, lasts ${duration}`;
}

function extent(items: WaterfallData): [number, number] {
	let start = Infinity;
	let end = -Infinity;
	const visit = (list: WaterfallData) => {
		for (const item of list) {
			if (item.pending !== true) {
				start = Math.min(start, item.start);
				end = Math.max(end, item.start + item.duration);
			}
			visit(item.children ?? []);
		}
	};
	visit(items);
	return Number.isFinite(start) && end > start ? [start, end] : [0, 1];
}

/**
 * **Use it** to compare the duration and overlap of calls in a trace. Give each span
 * a unique value and measure its start and duration in milliseconds on the same clock.
 * **Not for** a list of events at points in time. Use Timeline.
 *
 * The arrows follow the rows, cells and branches. Enter selects the focused span.
 * Supply a range to zoom. A bar clips at the range edges. Its duration stays visible.
 * Keep selection separate from the range. Restore the full trace by clearing `range`.
 * Explain an empty trace or a failed request in place of the chart.
 * For a trace that still runs, give a span `open`, its state as `icon` and `tone`,
 * and the intervals of real work as `segments`. A span that has not started is `pending`.
 *
 * [APG treegrid](https://www.w3.org/WAI/ARIA/apg/patterns/treegrid/) · [UI SDK](https://ui-sdk.dev/docs/react/components/waterfall)
 */
function Waterfall({
	className,
	items,
	locale,
	format = milliseconds,
	spanLabel = "Span",
	range,
	...props
}: Omit<ComponentProps<typeof Root>, "children" | "items"> & {
	items: WaterfallData;
	/** The heading of the first column: what one row is. */
	spanLabel?: string;
}) {
	const formatter =
		typeof format === "function" ? { format } : new Intl.NumberFormat(locale, format);
	const duration = (value: number) => formatter.format(value);
	return (
		<Root
			getBarLabel={barLabel}
			{...props}
			range={range}
			locale={locale}
			format={duration}
			items={items}
			className={partClass("@container/waterfall w-full min-w-0 text-xs tabular-nums", className)}
		>
			<WaterfallHeaderRow
				className={`${columns} mb-1 items-end border-b pb-2 font-medium text-muted-foreground`}
			>
				<WaterfallColumnHeader className="ps-1">{spanLabel}</WaterfallColumnHeader>
				<WaterfallColumnHeader className="min-w-0">
					<span className="@xl/waterfall:sr-only">Time</span>
					<WaterfallAxis maxTicks={5} className="relative hidden h-4 @xl/waterfall:block">
						{({ ticks }) =>
							ticks.map(({ time, label }) => (
								<WaterfallTick
									key={time}
									time={time}
									className="absolute start-(--waterfall-tick) border-s ps-1 whitespace-nowrap"
								>
									{label}
								</WaterfallTick>
							))
						}
					</WaterfallAxis>
				</WaterfallColumnHeader>
				<WaterfallColumnHeader className="pe-1 text-end wrap-anywhere">
					Duration
				</WaterfallColumnHeader>
			</WaterfallHeaderRow>
			<Rows items={items} duration={duration} range={range ?? extent(items)} />
		</Root>
	);
}

function Rows({
	items,
	duration,
	range,
}: {
	items: WaterfallData;
	duration: (value: number) => string;
	range: readonly [number, number];
}) {
	const [from, to] = range;
	return items.map((item) => {
		const { value, label, children, icon, note, tone = "default", segments } = item;
		const parts = (segments ?? []).flatMap((part) => {
			const start = Math.max(part.start, from);
			const end = Math.min(part.start + part.duration, to);
			return end > start
				? [
						{
							at: `${((start - from) * 100) / (to - from)}%`,
							size: `${((end - start) * 100) / (to - from)}%`,
						},
					]
				: [];
		});
		return (
			<Fragment key={value}>
				<WaterfallRow
					value={value}
					className={`${columns} min-h-8 rounded-md hover:bg-muted focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-ring data-selected:bg-highlight-wash data-selected:font-medium`}
				>
					<WaterfallRowHeader className="flex min-w-0 items-center rounded-md waterfall-indent focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-ring">
						{(children?.length ?? 0) > 0 ? (
							<WaterfallIndicator className="grid size-6 shrink-0 cursor-pointer place-items-center rounded-sm text-muted-foreground hover:text-highlight data-expanded:rotate-90 motion-safe:transition-transform rtl:-scale-x-100 rtl:data-expanded:-rotate-90">
								<ChevronRightIcon aria-hidden className="size-3.5" />
							</WaterfallIndicator>
						) : null}
						{icon !== undefined && <span className="flex shrink-0 ps-1">{icon}</span>}
						<span className="min-w-0 px-1 wrap-anywhere">
							{label}
							{note !== undefined && (
								<>
									{" "}
									<span className="font-normal text-muted-foreground">{note}</span>
								</>
							)}
						</span>
					</WaterfallRowHeader>
					<WaterfallBar
						className={cn(
							"relative min-w-0 rounded-sm focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-ring",
							item.pending !== true &&
								"before:absolute before:inset-y-0 before:start-(--waterfall-start) before:my-auto before:h-2 before:w-(--waterfall-size) before:min-w-px before:rounded-xs data-selected:before:bg-highlight",
							item.pending !== true && TONE_BEFORE[tone],
							parts.length > 0 && "before:opacity-30",
							item.open === true && "motion-safe:before:animate-pulse",
						)}
					>
						{parts.map((part) => (
							<span
								key={part.at}
								aria-hidden
								className={cn(
									"absolute inset-y-0 start-(--at) my-auto h-2 w-(--size) min-w-px rounded-xs",
									TONE[tone],
								)}
								style={{ "--at": part.at, "--size": part.size }}
							/>
						))}
					</WaterfallBar>
					<WaterfallCell className="flex min-w-0 items-center justify-end rounded-md px-1 wrap-anywhere text-muted-foreground focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-ring">
						{item.pending === true ? null : duration(item.duration)}
					</WaterfallCell>
				</WaterfallRow>
				{children && <Rows items={children} duration={duration} range={range} />}
			</Fragment>
		);
	});
}

export { Waterfall };
