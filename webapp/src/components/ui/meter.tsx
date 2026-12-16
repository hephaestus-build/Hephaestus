import {
	MeterIndicator as MeterIndicatorPrimitive,
	MeterLabel as MeterLabelPrimitive,
	Meter as MeterPrimitive,
	MeterTrack as MeterTrackPrimitive,
	MeterValue as MeterValuePrimitive,
} from "@ui-sdk/react/meter";
import { type ComponentProps, createContext, type ReactNode, useContext } from "react";

import { cn } from "cn";
import { rendersContent } from "@/lib/react-node";

/** Only a string: UI SDK also takes a function of the part's state, which no caller needs. */
type Styled<P> = Omit<P, "className"> & { className?: string };

const MeterRange = createContext<{ value: number; min: number; max: number } | null>(null);

/**
 * **Use it** for a measurement within a known range, such as storage used out of a quota.
 * **Not for** a task in progress. Use Progress for that, or a slider for a value someone can set.
 *
 * With no children, Meter supplies the track and indicator. If you add a label or value,
 * include MeterTrack with MeterIndicator or MeterSegments for a small whole-number range.
 *
 * Do: name the measurement with MeterLabel or aria-label and give the reading a unit.
 * Don't: rely on the length or color of the fill to tell someone how much remains.
 *
 * [APG meter](https://www.w3.org/WAI/ARIA/apg/patterns/meter/) · [UI SDK](https://ui-sdk.dev/docs/components/meter)
 */
function Meter({
	className,
	children,
	size = "default",
	tone = "default",
	value,
	min = 0,
	max = 100,
	...props
}: Omit<Styled<ComponentProps<typeof MeterPrimitive>>, "children"> & {
	children?: ReactNode;
	size?: "default" | "sm";
	tone?: "default" | "success";
}) {
	return (
		<MeterPrimitive
			value={value}
			min={min}
			max={max}
			data-size={size}
			data-tone={tone}
			className={cn(
				"group/meter flex rounded-sm",
				"focus-visible:ring-3 focus-visible:ring-focus-halo focus-visible:outline-1 focus-visible:outline-ring",
				size === "sm" ? "flex-col gap-1.5" : "flex-wrap gap-3",
				className,
			)}
			{...props}
		>
			{/* A custom track must replace the default. Callers that supply only a label or value also supply the track. */}
			{rendersContent(children) ? (
				<MeterRange value={{ value, min, max }}>{children}</MeterRange>
			) : (
				<MeterTrack>
					<MeterIndicator />
				</MeterTrack>
			)}
		</MeterPrimitive>
	);
}

/** Holds the indicator or a custom set of segments. */
function MeterTrack({ className, ...props }: Styled<ComponentProps<typeof MeterTrackPrimitive>>) {
	return (
		<MeterTrackPrimitive
			className={cn(
				"relative flex h-1 w-full items-center overflow-x-hidden rounded-full bg-muted group-data-[size=sm]/meter:h-2 has-[[data-slot=meter-segment]]:gap-1 has-[[data-slot=meter-segment]]:bg-transparent",
				className,
			)}
			{...props}
		/>
	);
}

/** Fills the fraction of the track between the minimum and the current value. */
function MeterIndicator({
	className,
	...props
}: Styled<ComponentProps<typeof MeterIndicatorPrimitive>>) {
	return (
		<MeterIndicatorPrimitive
			className={cn(
				"h-full bg-primary transition-all group-data-[tone=success]/meter:bg-success",
				className,
			)}
			{...props}
		/>
	);
}

/** Draws one segment per unit. The root announces the reading once for the whole track. */
function MeterSegments() {
	const range = useContext(MeterRange);
	if (!range) {
		throw new Error("MeterSegments needs a Meter");
	}
	const { min, max, value } = range;
	return Array.from({ length: max - min }, (_, index) => {
		const filled = min + index < value;
		return (
			<span
				key={index}
				aria-hidden
				data-slot="meter-segment"
				data-filled={filled ? "" : undefined}
				className={cn(
					"h-full flex-1 rounded-full",
					filled ? "bg-primary group-data-[tone=success]/meter:bg-success" : "bg-border",
				)}
			/>
		);
	});
}

/** Gives the measurement its accessible name. */
function MeterLabel({ className, ...props }: Styled<ComponentProps<typeof MeterLabelPrimitive>>) {
	return (
		<MeterLabelPrimitive
			className={cn("text-sm font-medium group-data-[size=sm]/meter:text-xs", className)}
			{...props}
		/>
	);
}

/** Shows the formatted reading or a label supplied by the caller. */
function MeterValue({ className, ...props }: Styled<ComponentProps<typeof MeterValuePrimitive>>) {
	return (
		<MeterValuePrimitive
			className={cn(
				"ml-auto text-sm text-muted-foreground tabular-nums group-data-[size=sm]/meter:ml-0 group-data-[size=sm]/meter:text-xs",
				className,
			)}
			{...props}
		/>
	);
}

export { Meter, MeterIndicator, MeterLabel, MeterSegments, MeterTrack, MeterValue };
