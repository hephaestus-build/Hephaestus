"use client";

import {
	type ComponentProps,
	type ComponentType,
	createContext,
	type ReactNode,
	useContext,
	useId,
} from "react";
import * as RechartsPrimitive from "recharts";
import type { TooltipValueType } from "recharts";
import { formatNumber } from "@/lib/numbers";

import { cn } from "cn";

const INITIAL_DIMENSION = { width: 320, height: 200 } as const;
type TooltipNameType = number | string;

export type ChartConfig = Record<
	string,
	{
		label?: ReactNode;
		icon?: ComponentType;
		/** A theme token such as `var(--color-chart-1)`. Use `var(--series-count)` to draw a series keyed by `count`. */
		color?: string;
	}
>;

interface ChartContextProps {
	config: ChartConfig;
}

const ChartContext = createContext<ChartContextProps | null>(null);

function useChart() {
	const context = useContext(ChartContext);

	if (!context) {
		throw new Error("useChart must be used within a <ChartContainer />");
	}

	return context;
}

/**
 * **Use it** to compare a series or show a trend with Recharts.
 * **Not for** looking up exact values. Use Table.
 *
 * Use a zero baseline for bars. Leave gaps where values are missing. Give each series a name
 * and distinguish overlapping lines with dashes as well as color.
 *
 * Set a title on the Recharts plot. Tab enters the plot and the arrow keys move between points.
 * Give the same values in text or a table so readers can compare points without a pointer.
 * Supply a height or let the container use its default 16∶9 ratio.
 *
 * [Recharts keyboard access](https://github.com/recharts/recharts/wiki/Recharts-and-accessibility) ·
 *
 * [WAI complex images](https://www.w3.org/WAI/tutorials/images/complex/)
 */
function ChartContainer({
	id,
	className,
	children,
	config,
	style,
	initialDimension = INITIAL_DIMENSION,
	...props
}: ComponentProps<"div"> & {
	/** Names, colors and icons for the plot, tooltip and legend, keyed by data field. */
	config: ChartConfig;
	children: ComponentProps<typeof RechartsPrimitive.ResponsiveContainer>["children"];
	/** Size used before the first measurement of the chart container. */
	initialDimension?: {
		width: number;
		height: number;
	};
}) {
	const uniqueId = useId();
	const chartId = `chart-${id ?? uniqueId.replaceAll(":", "")}`;

	const seriesColors = Object.fromEntries(
		Object.entries(config).flatMap(([key, series]) =>
			series.color === undefined ? [] : [[`--series-${key}`, series.color]],
		),
	);

	return (
		<ChartContext value={{ config }}>
			<div
				data-slot="chart"
				data-chart={chartId}
				// oxlint-disable-next-line shadcn/no-inline-styles -- Only the caller knows the series names for these scoped CSS variables.
				style={{ ...seriesColors, ...style }}
				className={cn(
					"flex aspect-video min-w-0 justify-center text-xs tabular-nums [&_.recharts-cartesian-axis-tick-value]:fill-muted-foreground [&_.recharts-cartesian-grid_line[stroke='#ccc']]:stroke-border [&_.recharts-curve.recharts-tooltip-cursor]:stroke-control-edge [&_.recharts-dot[stroke='#fff']]:stroke-transparent [&_.recharts-layer]:outline-hidden [&_.recharts-polar-grid_[stroke='#ccc']]:stroke-border [&_.recharts-radial-bar-background-sector]:fill-muted [&_.recharts-rectangle.recharts-tooltip-cursor]:fill-muted [&_.recharts-reference-line_[stroke='#ccc']]:stroke-border [&_.recharts-sector]:outline-hidden [&_.recharts-sector[stroke='#fff']]:stroke-transparent [&_.recharts-surface:focus-visible]:rounded-md [&_.recharts-surface:focus-visible]:outline-2 [&_.recharts-surface:focus-visible]:outline-offset-2 [&_.recharts-surface:focus-visible]:outline-ring",
					className,
				)}
				{...props}
			>
				<RechartsPrimitive.ResponsiveContainer initialDimension={initialDimension}>
					{children}
				</RechartsPrimitive.ResponsiveContainer>
			</div>
		</ChartContext>
	);
}

/** Recharts tooltip. Supply ChartTooltipContent to use the series configuration. */
const ChartTooltip = RechartsPrimitive.Tooltip;

/** Formats a hovered or focused value using the series label and product number format. */
function ChartTooltipContent({
	active,
	accessibilityLayer,
	payload,
	className,
	indicator = "dot",
	hideLabel = false,
	hideIndicator = false,
	label,
	labelFormatter,
	labelClassName,
	formatter,
	color,
	nameKey,
	labelKey,
}: ComponentProps<typeof RechartsPrimitive.Tooltip> &
	ComponentProps<"div"> & {
		hideLabel?: boolean;
		hideIndicator?: boolean;
		indicator?: "line" | "dot" | "dashed";
		nameKey?: string;
		labelKey?: string;
	} & RechartsPrimitive.DefaultTooltipContentProps<TooltipValueType, TooltipNameType>) {
	const { config } = useChart();

	if (active !== true || payload === undefined || payload.length === 0) {
		return null;
	}

	const tooltipLabel = ((): ReactNode => {
		if (hideLabel) {
			return null;
		}
		const [item] = payload;
		const key = labelKey ?? keyOf(item?.dataKey) ?? keyOf(item?.name) ?? "value";
		const itemConfig = getPayloadConfigFromPayload(config, item, key);
		const value =
			labelKey === undefined && (typeof label === "string" || typeof label === "number")
				? (config[label]?.label ?? label)
				: itemConfig?.label;

		if (labelFormatter) {
			return (
				<div className={cn("font-medium", labelClassName)}>{labelFormatter(value, payload)}</div>
			);
		}

		if (value === undefined || value === null || value === "") {
			return null;
		}

		return <div className={cn("font-medium", labelClassName)}>{value}</div>;
	})();

	const visible = payload.filter((item) => item.type !== "none");
	if (visible.length === 0) {
		return null;
	}
	const nestLabel = visible.length === 1 && indicator !== "dot";

	return (
		<div
			data-slot="chart-tooltip"
			role={accessibilityLayer === true ? "status" : undefined}
			className={cn(
				"grid max-w-56 min-w-32 items-start gap-1.5 rounded-lg border bg-popover px-2.5 py-2 text-xs wrap-anywhere text-popover-foreground shadow-lg",
				className,
			)}
		>
			{nestLabel ? null : tooltipLabel}
			<div className="grid gap-1.5">
				{visible.map((item, index) => {
					const key = nameKey ?? keyOf(item.dataKey) ?? keyOf(item.name) ?? "value";
					const itemConfig = getPayloadConfigFromPayload(config, item, key);
					const indicatorColor = color ?? payloadFill(item) ?? itemConfig?.color ?? item.color;

					return (
						<div
							key={item.graphicalItemId}
							className={cn(
								"flex w-full flex-wrap items-stretch gap-2 [&>svg]:h-2.5 [&>svg]:w-2.5 [&>svg]:text-muted-foreground",
								indicator === "dot" && "items-center",
							)}
						>
							{formatter && item.value !== undefined && item.name !== undefined ? (
								formatter(item.value, item.name, item, index, payload)
							) : (
								<>
									{itemConfig?.icon ? (
										<itemConfig.icon />
									) : (
										!hideIndicator && (
											<div
												className={cn(
													"shrink-0 rounded-xs border-(--color-border) bg-(--color-bg)",
													{
														"h-2.5 w-2.5": indicator === "dot",
														"w-1": indicator === "line",
														"w-0 border border-dashed bg-transparent": indicator === "dashed",
														"my-0.5": nestLabel && indicator === "dashed",
													},
												)}
												style={{
													"--color-bg": indicatorColor,
													"--color-border": indicatorColor,
												}}
											/>
										)
									)}
									<div
										className={cn(
											"flex min-w-0 flex-1 flex-wrap justify-between gap-x-3 gap-y-1 leading-snug",
											nestLabel ? "items-end" : "items-center",
										)}
									>
										<div className="grid gap-1.5">
											{nestLabel ? tooltipLabel : null}
											<span className="text-muted-foreground">
												{itemConfig?.label ?? item.name}
											</span>
										</div>
										{item.value !== undefined && (
											<span className="font-medium text-foreground tabular-nums">
												{typeof item.value === "number"
													? formatNumber(item.value)
													: String(item.value)}
												{item.unit}
											</span>
										)}
									</div>
								</>
							)}
						</div>
					);
				})}
			</div>
		</div>
	);
}

/** Recharts legend. Supply ChartLegendContent for matching labels and icons. */
const ChartLegend = RechartsPrimitive.Legend;

/** Matches legend entries to the labels and icons in the chart configuration. */
function ChartLegendContent({
	className,
	hideIcon = false,
	payload,
	verticalAlign = "bottom",
	nameKey,
}: ComponentProps<"div"> & {
	hideIcon?: boolean;
	nameKey?: string;
} & RechartsPrimitive.DefaultLegendContentProps) {
	const { config } = useChart();

	if (payload === undefined || payload.length === 0) {
		return null;
	}

	return (
		<div
			className={cn(
				"flex flex-wrap items-center justify-center gap-x-4 gap-y-1.5 text-xs text-muted-foreground",
				verticalAlign === "top" ? "pb-3" : "pt-3",
				className,
			)}
		>
			{payload
				.filter((item) => item.type !== "none")
				.map((item, index) => {
					const key = nameKey ?? keyOf(item.dataKey) ?? item.value ?? "value";
					const itemConfig = getPayloadConfigFromPayload(config, item, key);

					return (
						<div
							key={index}
							className="flex min-w-0 items-center gap-1.5 wrap-anywhere [&>svg]:h-3 [&>svg]:w-3 [&>svg]:text-muted-foreground"
						>
							{itemConfig?.icon && !hideIcon ? (
								<itemConfig.icon />
							) : (
								<span
									aria-hidden
									className={cn(
										"shrink-0 rounded-xs",
										stringField(item.payload, "strokeDasharray") === undefined
											? "size-2 bg-(--series)"
											: "w-5 border-t-2 border-dashed border-(--series)",
									)}
									style={{ "--series": itemConfig?.color ?? item.color }}
								/>
							)}
							{itemConfig?.label ?? item.value ?? key}
						</div>
					);
				})}
		</div>
	);
}

/** A data key or series name as a config key; a function key names nothing a config can hold. */
function keyOf(value: unknown): string | undefined {
	return typeof value === "string" || typeof value === "number" ? String(value) : undefined;
}

/** The fill a bar or sector drew with, which the payload carries on its datum. */
function payloadFill(item: { payload?: unknown }): string | undefined {
	const datum: unknown = item.payload;
	if (typeof datum === "object" && datum !== null && "fill" in datum) {
		return typeof datum.fill === "string" ? datum.fill : undefined;
	}
	return undefined;
}

function stringField(value: unknown, key: string): string | undefined {
	if (typeof value !== "object" || value === null || !(key in value)) {
		return undefined;
	}
	const field: unknown = Reflect.get(value, key);
	return typeof field === "string" ? field : undefined;
}

function getPayloadConfigFromPayload(config: ChartConfig, payload: unknown, key: string) {
	if (typeof payload !== "object" || payload === null) {
		return;
	}

	const payloadPayload: unknown = Reflect.get(payload, "payload");
	const configLabelKey = stringField(payload, key) ?? stringField(payloadPayload, key) ?? key;

	return configLabelKey in config ? config[configLabelKey] : config[key];
}

export { ChartContainer, ChartLegend, ChartLegendContent, ChartTooltip, ChartTooltipContent };
