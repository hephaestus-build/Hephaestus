import {
	MeterIndicator as MeterIndicatorPrimitive,
	MeterLabel as MeterLabelPrimitive,
	Meter as MeterPrimitive,
	MeterTrack as MeterTrackPrimitive,
	MeterValue as MeterValuePrimitive,
} from "@ui-sdk/react/meter";
import type { ComponentProps, ReactNode } from "react";

import { cn } from "cn";
import { rendersContent } from "@/lib/react-node";

/** Only a string: UI SDK also takes a function of the part's state, which no caller needs. */
type Styled<P> = Omit<P, "className"> & { className?: string };

/**
 * **Use it** for a measurement within a known range, such as storage used out of a quota.
 * **Not for** a task in progress. Use Progress for that, or a slider for a value someone can set.
 *
 * With no children, Meter supplies the track and indicator. If you add a label or value,
 * include MeterTrack with MeterIndicator or your own segments.
 *
 * Do: name the measurement with MeterLabel or aria-label and give the reading a unit.
 * Don't: rely on the length or color of the fill to tell someone how much remains.
 *
 * [APG meter](https://www.w3.org/WAI/ARIA/apg/patterns/meter/) · [UI SDK](https://ui-sdk.dev/docs/components/meter)
 */
function Meter({
	className,
	children,
	...props
}: Omit<Styled<ComponentProps<typeof MeterPrimitive>>, "children"> & { children?: ReactNode }) {
	return (
		<MeterPrimitive className={cn("flex flex-wrap gap-3", className)} {...props}>
			{/* A custom track must replace the default. Callers that supply only a label or value also supply the track. */}
			{rendersContent(children) ? (
				children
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
				"relative flex h-1 w-full items-center overflow-x-hidden rounded-full bg-muted",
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
			className={cn("h-full bg-primary transition-all", className)}
			{...props}
		/>
	);
}

/** Gives the measurement its accessible name. */
function MeterLabel({ className, ...props }: Styled<ComponentProps<typeof MeterLabelPrimitive>>) {
	return <MeterLabelPrimitive className={cn("text-sm font-medium", className)} {...props} />;
}

/** Shows the formatted reading or a label supplied by the caller. */
function MeterValue({ className, ...props }: Styled<ComponentProps<typeof MeterValuePrimitive>>) {
	return (
		<MeterValuePrimitive
			className={cn("ml-auto text-sm text-muted-foreground tabular-nums", className)}
			{...props}
		/>
	);
}

export { Meter, MeterIndicator, MeterLabel, MeterTrack, MeterValue };
