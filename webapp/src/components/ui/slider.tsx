import {
	SliderControl as SliderControlPrimitive,
	SliderIndicator as SliderIndicatorPrimitive,
	Slider as SliderPrimitive,
	SliderThumb as SliderThumbPrimitive,
	SliderTrack as SliderTrackPrimitive,
	SliderValue as SliderValuePrimitive,
} from "@ui-sdk/react/slider";
import type { ComponentProps } from "react";

import { partClass } from "@/components/ui/part-class";

/**
 * One number, or a range of them, on a scale that a person drags or steps along.
 *
 * **Use it** for a setting where nearby values are all reasonable and the position on the scale helps, such as a share or a span of hours.
 * **Not for** an exact figure such as a budget: use `NumberInput`. Not for a few named choices: use `SegmentedControl`.
 *
 * Pass a number for one thumb, or an array with one number per thumb. Then give each thumb its `index` and an `aria-label`.
 * Put `FieldLabel` and `SliderValue` above the control, where a finger on the thumb does not cover them.
 *
 * `onValueChange` runs on every step of a drag. Save in `onValueCommit`, which runs once the pointer lifts or the key comes up.
 * The arrow keys move one `step`. Page Up, Page Down and Shift with an arrow key move `largeStep`. Escape cancels a drag.
 *
 * Do: set `format`, so the value and a screen reader say the unit. Don't: ask for a step that is smaller than a pixel of the track.
 *
 * [APG slider](https://www.w3.org/WAI/ARIA/apg/patterns/slider/) · [APG multi-thumb slider](https://www.w3.org/WAI/ARIA/apg/patterns/slider-multithumb/) · [UI SDK](https://ui-sdk.dev/docs/react/components/slider)
 */
function Slider<Value extends number | number[] = number | number[]>({
	className,
	thumbAlignment = "edge",
	...props
}: ComponentProps<typeof SliderPrimitive<Value>>) {
	return (
		<SliderPrimitive<Value>
			thumbAlignment={thumbAlignment}
			className={partClass(
				"group/slider flex w-full min-w-0 flex-col data-vertical:h-40 data-vertical:items-center",
				className,
			)}
			{...props}
		/>
	);
}

/** Shows the formatted value, or both ends of a range. The thumb announces its own value, so this stays silent. */
function SliderValue({ className, ...props }: ComponentProps<typeof SliderValuePrimitive>) {
	return (
		<SliderValuePrimitive
			className={partClass("ms-auto text-sm text-muted-foreground tabular-nums", className)}
			{...props}
		/>
	);
}

/** Takes presses and drags around the track, and moves the nearest thumb. It is taller on a touch screen. */
function SliderControl({ className, ...props }: ComponentProps<typeof SliderControlPrimitive>) {
	return (
		<SliderControlPrimitive
			className={partClass(
				"flex h-8 w-full cursor-pointer items-center select-none data-vertical:h-full data-vertical:w-8 data-vertical:justify-center data-readonly:cursor-default data-disabled:cursor-not-allowed data-disabled:opacity-50 pointer-coarse:data-horizontal:h-11 pointer-coarse:data-vertical:w-11",
				className,
			)}
			{...props}
		/>
	);
}

/** The rail from the minimum to the maximum. */
function SliderTrack({ className, ...props }: ComponentProps<typeof SliderTrackPrimitive>) {
	return (
		<SliderTrackPrimitive
			className={partClass(
				"h-1 w-full rounded-full bg-control-edge outline-1 outline-transparent data-vertical:h-full data-vertical:w-1",
				className,
			)}
			{...props}
		/>
	);
}

/** Fills the track up to a single thumb, or between the ends of a range. */
function SliderIndicator({ className, ...props }: ComponentProps<typeof SliderIndicatorPrimitive>) {
	return (
		<SliderIndicatorPrimitive
			className={partClass(
				"rounded-full bg-primary data-horizontal:h-full data-vertical:w-full forced-colors:bg-[CanvasText]",
				className,
			)}
			{...props}
		/>
	);
}

/** The handle of one value. A read-only thumb is a small dot, because nothing can move it. */
function SliderThumb({ className, ...props }: ComponentProps<typeof SliderThumbPrimitive>) {
	return (
		<SliderThumbPrimitive
			className={partClass(
				"size-5 cursor-grab rounded-full border-2 border-primary bg-background shadow-sm transition-[scale] duration-150 ease-out before:absolute before:-inset-1 before:rounded-full group-aria-invalid/slider:border-destructive has-[:focus-visible]:outline-1 has-[:focus-visible]:outline-ring has-[:focus-visible]:ring-3 has-[:focus-visible]:ring-focus-halo has-[[aria-invalid=true]]:border-destructive data-dragging:cursor-grabbing data-readonly:size-3 data-readonly:cursor-default data-readonly:bg-primary data-disabled:cursor-not-allowed motion-safe:data-dragging:scale-110",
				className,
			)}
			{...props}
		/>
	);
}

export { Slider, SliderControl, SliderIndicator, SliderThumb, SliderTrack, SliderValue };
