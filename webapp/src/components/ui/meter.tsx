import {
	MeterIndicator as MeterIndicatorPrimitive,
	MeterLabel as MeterLabelPrimitive,
	Meter as MeterPrimitive,
	MeterTrack as MeterTrackPrimitive,
	MeterValue as MeterValuePrimitive,
} from "@ui-sdk/react/meter";
import { type ComponentProps, createContext, type ReactNode, useContext } from "react";

import { cn } from "cn";
import { partClass } from "@/components/ui/part-class";
import { rendersContent } from "@/lib/react-node";

const MAX_SEGMENTS = 20;
const MeterRange = createContext<{ count: number; percent: number } | null>(null);

/**
 * **Use it** for a measurement within a known range, such as storage used out of a quota.
 * **Not for** a task in progress. Use Progress for that. For a value that someone sets, use `NumberInput`.
 *
 * With no children, Meter supplies the track and indicator. If you add a label or value,
 * include MeterTrack with MeterIndicator or MeterSegments for a small whole-number range.
 *
 * Do: name the measurement with MeterLabel or aria-label and give the reading a unit.
 * Don't: rely on the length or color of the fill to tell someone how much remains.
 *
 * [APG meter](https://www.w3.org/WAI/ARIA/apg/patterns/meter/) · [UI SDK](https://ui-sdk.dev/docs/react/components/meter)
 */
function Meter({
	className,
	children,
	size = "default",
	tone = "default",
	value,
	min: minimum = 0,
	max: maximum = 100,
	...props
}: Omit<ComponentProps<typeof MeterPrimitive>, "children"> & {
	children?: ReactNode;
	/** The small layout stacks the label and reading above a thicker track. */
	size?: "default" | "sm";
	/** Use success for a positive outcome that is also clear from the text. */
	tone?: "default" | "success";
}) {
	// Match the SDK's gauge bounds. Its render state supplies the clamped percentage.
	const min = Number.isFinite(minimum) ? minimum : 0;
	const max = Math.max(min, Number.isFinite(maximum) ? maximum : 100);
	const count = Math.min(MAX_SEGMENTS, Math.ceil(max - min));
	return (
		<MeterPrimitive
			value={value}
			min={min}
			max={max}
			data-size={size}
			data-tone={tone}
			className={partClass(
				cn(
					"group/meter flex rounded-sm",
					"focus-visible:ring-3 focus-visible:ring-focus-halo focus-visible:outline-1 focus-visible:outline-ring",
					size === "sm" ? "flex-col gap-1.5" : "flex-wrap gap-x-3 gap-y-2",
				),
				className,
			)}
			{...props}
		>
			{/* A custom track must replace the default. Callers that supply only a label or value also supply the track. */}
			{rendersContent(children) ? (
				({ percent }) => <MeterRange value={{ count, percent }}>{children}</MeterRange>
			) : (
				<MeterTrack>
					<MeterIndicator />
				</MeterTrack>
			)}
		</MeterPrimitive>
	);
}

/** Holds the indicator or a custom set of segments. */
function MeterTrack({ className, ...props }: ComponentProps<typeof MeterTrackPrimitive>) {
	return (
		<MeterTrackPrimitive
			className={partClass(
				"relative flex h-1 w-full items-center overflow-x-hidden rounded-full bg-muted group-data-[size=sm]/meter:h-2 has-[[data-slot=meter-segment]]:gap-1 has-[[data-slot=meter-segment]]:bg-transparent",
				className,
			)}
			{...props}
		/>
	);
}

/** Fills the fraction of the track between the minimum and the current value. */
function MeterIndicator({ className, ...props }: ComponentProps<typeof MeterIndicatorPrimitive>) {
	return (
		<MeterIndicatorPrimitive
			className={partClass(
				"h-full rounded-full bg-foreground motion-safe:transition-[width] motion-safe:duration-200 motion-safe:ease-out group-data-[tone=success]/meter:bg-success",
				className,
			)}
			{...props}
		/>
	);
}

/**
 * Rounds the range up to a whole number of segments, up to 20. The fill rounds to
 * the nearest segment, with ties rounded up. The root announces the original reading.
 */
function MeterSegments() {
	const range = useContext(MeterRange);
	if (!range) {
		throw new Error("MeterSegments needs a Meter");
	}
	const { count, percent } = range;
	const filledCount = Math.round((percent * count) / 100);
	return Array.from({ length: count }, (_, index) => {
		const filled = index < filledCount;
		return (
			<span
				key={index}
				aria-hidden
				data-slot="meter-segment"
				data-filled={filled ? "" : undefined}
				className={cn(
					"h-full flex-1 rounded-full",
					filled ? "bg-foreground group-data-[tone=success]/meter:bg-success" : "bg-border",
				)}
			/>
		);
	});
}

/** Gives the measurement its accessible name. */
function MeterLabel({ className, ...props }: ComponentProps<typeof MeterLabelPrimitive>) {
	return (
		<MeterLabelPrimitive
			className={partClass(
				"min-w-0 text-sm font-medium wrap-anywhere group-data-[size=sm]/meter:text-xs",
				className,
			)}
			{...props}
		/>
	);
}

/** Shows the formatted reading or a label supplied by the caller. */
function MeterValue({ className, ...props }: ComponentProps<typeof MeterValuePrimitive>) {
	return (
		<MeterValuePrimitive
			className={partClass(
				"ms-auto text-sm text-muted-foreground tabular-nums group-data-[size=sm]/meter:ms-0 group-data-[size=sm]/meter:text-xs",
				className,
			)}
			{...props}
		/>
	);
}

export { Meter, MeterIndicator, MeterLabel, MeterSegments, MeterTrack, MeterValue };
