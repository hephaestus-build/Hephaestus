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
	type WaterfallData,
} from "@ui-sdk/react/waterfall";
import { ChevronRightIcon } from "lucide-react";
import { Fragment, type ComponentProps } from "react";

import { partClass } from "@/components/ui/part-class";

const milliseconds = {
	style: "unit",
	unit: "millisecond",
	unitDisplay: "narrow",
	maximumFractionDigits: 3,
} satisfies Intl.NumberFormatOptions;

type BarTone = (value: string) => "destructive" | "highlight" | "warning" | undefined;
type WaitStart = (value: string) => number | undefined;

const columns =
	"grid grid-cols-[44%_minmax(0,1fr)_26%] @sm/waterfall:grid-cols-[30%_minmax(0,1fr)_6rem]";

/**
 * **Use it** to compare the duration and overlap of calls in a trace. Give each span
 * a unique value and measure its start and duration in milliseconds on the same clock.
 * **Not for** a list of events at points in time. Use Timeline.
 *
 * The arrows follow the rows, cells and branches. Enter selects the focused span.
 * Supply a range to zoom. A bar clips at the range edges. Its duration stays visible.
 * Keep selection separate from the range. Restore the full trace by clearing `range`.
 * Explain an empty trace or a failed request in place of the chart.
 *
 * [APG treegrid](https://www.w3.org/WAI/ARIA/apg/patterns/treegrid/) · [UI SDK](https://ui-sdk.dev/docs/react/components/waterfall)
 */
function Waterfall({
	className,
	items,
	locale,
	format = milliseconds,
	rowLabel = "Span",
	formatTick,
	getBarTone,
	getWaitStart,
	...props
}: Omit<ComponentProps<typeof Root>, "children"> & {
	/** The name of the timed items in the first column. */
	rowLabel?: string;
	/** Keep one scale on the axis when durations use different units. */
	formatTick?: (milliseconds: number) => string;
	/** Draw attention to spans such as a failure. Include the same information in the label. */
	getBarTone?: BarTone;
	/** With an explicit range, draw the wait before a span from this time on the same clock. */
	getWaitStart?: WaitStart;
}) {
	const formatter =
		typeof format === "function" ? { format } : new Intl.NumberFormat(locale, format);
	const duration = (value: number) => formatter.format(value);
	return (
		<Root
			{...props}
			locale={locale}
			format={duration}
			items={items}
			className={partClass("@container/waterfall w-full min-w-0 text-xs tabular-nums", className)}
		>
			<WaterfallHeaderRow
				className={`${columns} sticky top-0 z-10 mb-1 items-end border-b bg-background pt-1 pb-2 font-medium text-muted-foreground`}
			>
				<WaterfallColumnHeader className="ps-1">{rowLabel}</WaterfallColumnHeader>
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
									{formatTick?.(time) ?? label}
								</WaterfallTick>
							))
						}
					</WaterfallAxis>
				</WaterfallColumnHeader>
				<WaterfallColumnHeader className="pe-1 text-end wrap-anywhere">
					Duration
				</WaterfallColumnHeader>
			</WaterfallHeaderRow>
			<Rows
				items={items}
				duration={duration}
				getBarTone={getBarTone}
				getWaitStart={getWaitStart}
				range={props.range}
			/>
		</Root>
	);
}

function WaitBar({ from, to, range }: { from?: number; to: number; range?: [number, number] }) {
	if (from === undefined || !range || range[1] <= range[0]) {
		return null;
	}
	const start = Math.max(from, range[0]);
	const end = Math.min(to, range[1]);
	if (end <= start) {
		return null;
	}
	const width = range[1] - range[0];
	return (
		<span
			aria-hidden
			data-slot="waterfall-wait"
			className="absolute inset-y-0 start-(--wait-start) my-auto h-1 w-(--wait-size) rounded-xs bg-warning"
			style={{
				"--wait-start": `${((start - range[0]) / width) * 100}%`,
				"--wait-size": `${((end - start) / width) * 100}%`,
			}}
		/>
	);
}

function Rows({
	range,
	getWaitStart,
	items,
	duration,
	getBarTone,
}: {
	items: WaterfallData;
	range?: [number, number];
	getWaitStart?: WaitStart;
	getBarTone?: BarTone;
	duration: (value: number) => string;
}) {
	return items.map(({ value, label, children, start, duration: elapsed }) => (
		<Fragment key={value}>
			<WaterfallRow
				value={value}
				className={`${columns} min-h-8 scroll-mt-10 rounded-md hover:bg-muted focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-ring data-selected:bg-highlight-wash data-selected:font-medium`}
			>
				<WaterfallRowHeader className="flex min-w-0 items-center rounded-md waterfall-indent focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-ring">
					{(children?.length ?? 0) > 0 ? (
						<WaterfallIndicator className="grid size-6 shrink-0 cursor-pointer place-items-center rounded-sm text-muted-foreground hover:text-highlight data-expanded:rotate-90 motion-safe:transition-transform rtl:-scale-x-100 rtl:data-expanded:-rotate-90">
							<ChevronRightIcon aria-hidden className="size-3.5" />
						</WaterfallIndicator>
					) : (
						<span aria-hidden className="size-6 shrink-0" />
					)}
					<span className="min-w-0 px-1 wrap-anywhere">{label}</span>
				</WaterfallRowHeader>
				<WaterfallBar
					data-tone={getBarTone?.(value)}
					className="relative min-w-0 rounded-sm before:absolute before:inset-y-0 before:start-(--waterfall-start) before:my-auto before:h-2 before:w-(--waterfall-size) before:rounded-xs before:bg-muted-foreground focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-ring data-selected:before:bg-highlight data-[tone=destructive]:before:bg-destructive data-[tone=highlight]:before:bg-highlight data-[tone=warning]:before:bg-warning"
				>
					{getWaitStart && <WaitBar from={getWaitStart(value)} to={start} range={range} />}
				</WaterfallBar>
				<WaterfallCell className="flex min-w-0 items-center justify-end rounded-md px-1 wrap-anywhere text-muted-foreground focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-ring">
					{duration(elapsed)}
				</WaterfallCell>
			</WaterfallRow>
			{children && (
				<Rows
					items={children}
					duration={duration}
					getBarTone={getBarTone}
					range={range}
					getWaitStart={getWaitStart}
				/>
			)}
		</Fragment>
	));
}

export { Waterfall };
export type { WaterfallData } from "@ui-sdk/react/waterfall";
