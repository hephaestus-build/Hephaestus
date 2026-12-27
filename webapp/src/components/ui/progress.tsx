import {
	ProgressIndicator as ProgressIndicatorPrimitive,
	ProgressLabel as ProgressLabelPrimitive,
	Progress as ProgressPrimitive,
	ProgressTrack as ProgressTrackPrimitive,
	ProgressValue as ProgressValuePrimitive,
} from "@ui-sdk/react/progress";
import type { ComponentProps, ReactNode } from "react";

import { partClass } from "@/components/ui/part-class";
import { rendersContent } from "@/lib/react-node";

/**
 * **Use it** to show how much of a task has finished. Set `value={null}` when the total is unknown.
 * **Not for** a standing measurement such as storage used. Use Meter.
 *
 * Name the task with ProgressLabel or `aria-label`. With custom children, include ProgressTrack
 * and ProgressIndicator. Set `getValueLabel` to explain units or a nonzero starting point.
 *
 * [UI SDK](https://ui-sdk.dev/docs/react/components/progress)
 */
function Progress({
	className,
	children,
	...props
}: Omit<ComponentProps<typeof ProgressPrimitive>, "children"> & { children?: ReactNode }) {
	return (
		<ProgressPrimitive
			className={partClass("flex min-w-0 flex-wrap gap-x-3 gap-y-2", className)}
			{...props}
		>
			{rendersContent(children) ? (
				children
			) : (
				<ProgressTrack>
					<ProgressIndicator />
				</ProgressTrack>
			)}
		</ProgressPrimitive>
	);
}

/** Bounds the indicator and follows the surrounding writing direction. */
function ProgressTrack({ className, ...props }: ComponentProps<typeof ProgressTrackPrimitive>) {
	return (
		<ProgressTrackPrimitive
			className={partClass(
				"relative flex h-1 w-full items-center overflow-x-hidden rounded-full bg-muted",
				className,
			)}
			{...props}
		/>
	);
}

/** Fills the track to the SDK percentage. An unknown value uses a muted pulse unless motion is reduced. */
function ProgressIndicator({
	className,
	...props
}: ComponentProps<typeof ProgressIndicatorPrimitive>) {
	return (
		<ProgressIndicatorPrimitive
			className={partClass(
				"h-full rounded-full bg-foreground motion-safe:transition-[width] motion-safe:duration-200 motion-safe:ease-out data-indeterminate:w-full data-indeterminate:opacity-50 motion-safe:data-indeterminate:animate-pulse",
				className,
			)}
			{...props}
		/>
	);
}

/** Name the task here or supply an accessible label on the root. */
function ProgressLabel({ className, ...props }: ComponentProps<typeof ProgressLabelPrimitive>) {
	return (
		<ProgressLabelPrimitive
			className={partClass("min-w-0 text-sm font-medium wrap-anywhere", className)}
			{...props}
		/>
	);
}

/** The SDK’s formatted reading. The root already announces it. */
function ProgressValue({ className, ...props }: ComponentProps<typeof ProgressValuePrimitive>) {
	return (
		<ProgressValuePrimitive
			className={partClass("ms-auto text-sm text-muted-foreground tabular-nums", className)}
			{...props}
		/>
	);
}

export { Progress, ProgressIndicator, ProgressLabel, ProgressTrack, ProgressValue };
