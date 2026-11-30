import {
	ProgressIndicator as ProgressIndicatorPrimitive,
	ProgressLabel as ProgressLabelPrimitive,
	Progress as ProgressPrimitive,
	ProgressTrack as ProgressTrackPrimitive,
	ProgressValue as ProgressValuePrimitive,
} from "@ui-sdk/react/progress";
import type { ComponentProps, ReactNode } from "react";

import { cn } from "cn";
import { rendersContent } from "@/lib/react-node";

/** Only a string: UI SDK also takes a function of the part's state, which no caller needs. */
type Styled<P> = Omit<P, "className"> & { className?: string };

/**
 * ⚠️ Diverges from the shadcn registry — `shadcn add progress` drops the following; re-apply it.
 *
 * The default track renders only when the caller passes no children. Upstream appends it after
 * whatever is passed, so a caller composing its own `ProgressTrack` would get two. The cost: a
 * caller passing only `ProgressLabel` or `ProgressValue` must pass the track too.
 */
function Progress({
	className,
	children,
	...props
}: Omit<Styled<ComponentProps<typeof ProgressPrimitive>>, "children"> & { children?: ReactNode }) {
	return (
		<ProgressPrimitive className={cn("flex flex-wrap gap-3", className)} {...props}>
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

function ProgressTrack({
	className,
	...props
}: Styled<ComponentProps<typeof ProgressTrackPrimitive>>) {
	return (
		<ProgressTrackPrimitive
			className={cn(
				"relative flex h-1 w-full items-center overflow-x-hidden rounded-full bg-muted",
				className,
			)}
			{...props}
		/>
	);
}

function ProgressIndicator({
	className,
	...props
}: Styled<ComponentProps<typeof ProgressIndicatorPrimitive>>) {
	return (
		<ProgressIndicatorPrimitive
			className={cn("h-full bg-primary transition-all", className)}
			{...props}
		/>
	);
}

function ProgressLabel({
	className,
	...props
}: Styled<ComponentProps<typeof ProgressLabelPrimitive>>) {
	return <ProgressLabelPrimitive className={cn("text-sm font-medium", className)} {...props} />;
}

function ProgressValue({
	className,
	...props
}: Styled<ComponentProps<typeof ProgressValuePrimitive>>) {
	return (
		<ProgressValuePrimitive
			className={cn("ml-auto text-sm text-muted-foreground tabular-nums", className)}
			{...props}
		/>
	);
}

export { Progress, ProgressIndicator, ProgressLabel, ProgressTrack, ProgressValue };
