import {
	ColorPickerAreaCanvas,
	ColorPickerArea as ColorPickerAreaPrimitive,
	ColorPickerAreaThumb,
	ColorPickerEyeDropper as ColorPickerEyeDropperPrimitive,
	ColorPickerInput as ColorPickerInputPrimitive,
	ColorPicker as ColorPickerPrimitive,
	ColorPickerSlider as ColorPickerSliderPrimitive,
	ColorPickerSliderThumb,
	ColorPickerSwatches as ColorPickerSwatchesPrimitive,
	ColorPickerSwatchItem as ColorPickerSwatchItemPrimitive,
	ColorPickerSwatch as ColorPickerSwatchPrimitive,
} from "@ui-sdk/react/color-picker";
import { PipetteIcon } from "lucide-react";
import type { ComponentProps } from "react";

import { cn } from "cn";
import type { AccessibleNameProps } from "@/components/ui/accessible-name";
import { buttonVariants } from "@/components/ui/button";
import { entryControl } from "@/components/ui/entry-class";

/** Only a string: UI SDK also takes a function of the part's state, which no caller needs. */
type Styled<P> = Omit<P, "className" | "children"> & { className?: string };
type Named<P> = Omit<P, "aria-label" | "aria-labelledby"> & AccessibleNameProps;

// Forced colors would replace the color that these parts exist to show.
const colorSurface = "forced-color-adjust-none data-disabled:opacity-50";

// Both layers are images: the color with its alpha, over a checkerboard that shows through it.
const swatchFill =
	// oxlint-disable-next-line shadcn/no-arbitrary-values -- No utility layers a picker variable over a checkerboard; both checks are theme tokens.
	"[background:linear-gradient(var(--color-picker-color),var(--color-picker-color)),repeating-conic-gradient(var(--muted)_0_25%,var(--background)_0_50%)_0_0/8px_8px]";
const trackFill =
	// oxlint-disable-next-line shadcn/no-arbitrary-values -- No utility layers a picker variable over a checkerboard; both checks are theme tokens.
	"[background:var(--color-slider-spectrum,var(--color-slider-background)),repeating-conic-gradient(var(--muted)_0_25%,var(--background)_0_50%)_0_0/8px_8px]";

// Black and white together, because a thumb sits on any color and one theme color would vanish on some.
const thumb =
	"size-4 rounded-full border-2 border-white bg-(--color-picker-color) ring-1 ring-black/50 focus-visible:ring-2 focus-visible:ring-black focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-white data-out-of-gamut:border-dashed";

/**
 * A color that a person drags to, types, or picks from presets. The value is a CSS color string.
 *
 * **Use it** when any color is a valid answer, such as the color of a label or a brand accent.
 * **Not for** a choice among a few named colors: use `RadioGroup` or `Select`, so each color has its name on screen.
 *
 * Put it in a `Field` for its label, or pass `aria-label`. Inside a `Popover` it takes the space of one button.
 * Keep `ColorPickerInput` beside the area. A person can then enter an exact color without a drag.
 *
 * `onValueChange` runs on each step of a drag and `onValueCommit` when the drag, the key or the typed color ends. Save on commit.
 * `space` sets what the area and the slider edit, and `format` how the value is written.
 *
 * Do: show the chosen color where it will appear, with its text. Don't: use a color alone to tell two things apart.
 *
 * [APG slider](https://www.w3.org/WAI/ARIA/apg/patterns/slider/) · [APG listbox](https://www.w3.org/WAI/ARIA/apg/patterns/listbox/) · [UI SDK](https://ui-sdk.dev/docs/react/components/color-picker)
 */
function ColorPicker({
	className,
	...props
}: Omit<ComponentProps<typeof ColorPickerPrimitive>, "className"> & { className?: string }) {
	return (
		<ColorPickerPrimitive
			className={cn("flex w-full max-w-64 min-w-0 flex-col gap-3", className)}
			{...props}
		/>
	);
}

/** Edits two channels at once, such as saturation and brightness. A press moves the thumb there. */
function ColorPickerArea({
	className,
	...props
}: Omit<Styled<ComponentProps<typeof ColorPickerAreaPrimitive>>, "x" | "y">) {
	return (
		<ColorPickerAreaPrimitive
			className={cn(
				colorSurface,
				"h-40 w-full cursor-crosshair rounded-lg bg-(image:--color-area-background) ring-1 ring-control-edge ring-inset data-disabled:cursor-not-allowed",
				className,
			)}
			{...props}
		>
			{({ space }) => (
				<>
					{/* No CSS gradient draws the channels of these two spaces. */}
					{(space === "srgb" || space === "oklch") && (
						<ColorPickerAreaCanvas className="rounded-[inherit]" />
					)}
					<ColorPickerAreaThumb className={cn(thumb, "-translate-1/2 rtl:translate-x-1/2")} />
				</>
			)}
		</ColorPickerAreaPrimitive>
	);
}

/** Edits one `channel`: the hue by default, or `alpha` for transparency. */
function ColorPickerSlider({
	className,
	...props
}: Omit<Styled<ComponentProps<typeof ColorPickerSliderPrimitive>>, "orientation">) {
	return (
		<ColorPickerSliderPrimitive
			className={cn(
				colorSurface,
				trackFill,
				"h-3 w-full rounded-full ring-1 ring-control-edge ring-inset before:absolute before:inset-x-0 before:-inset-y-1.5 data-disabled:cursor-not-allowed",
				className,
			)}
			{...props}
		>
			{/* Shifted by its own position, so the thumb stays inside the track at both ends. */}
			<ColorPickerSliderThumb
				className={cn(
					thumb,
					"top-1/2 -translate-x-(--color-slider-thumb-position) -translate-y-1/2 rtl:translate-x-(--color-slider-thumb-position)",
				)}
			/>
		</ColorPickerSliderPrimitive>
	);
}

/** Reads any CSS color on Enter or blur, such as `#0ea5e9` or `rebeccapurple`. Other text returns to the value. A code reads left to right on every page. */
function ColorPickerInput({
	className,
	...props
}: Named<Styled<ComponentProps<typeof ColorPickerInputPrimitive>>>) {
	return (
		<ColorPickerInputPrimitive
			dir="ltr"
			className={cn(entryControl, "h-8 py-1 font-mono", className)}
			{...props}
		/>
	);
}

/** Shows the current color. Its name describes the color, such as "vivid blue". */
function ColorPickerSwatch({
	className,
	...props
}: Styled<ComponentProps<typeof ColorPickerSwatchPrimitive>>) {
	return (
		<ColorPickerSwatchPrimitive
			className={cn(
				colorSurface,
				swatchFill,
				"size-8 shrink-0 rounded-lg border border-control-edge",
				className,
			)}
			{...props}
		/>
	);
}

/** Picks a color from anywhere on the screen. It hides in a browser that cannot. */
function ColorPickerEyeDropper({
	className,
	"aria-label": ariaLabel = "Pick a color from the screen",
	...props
}: Styled<ComponentProps<typeof ColorPickerEyeDropperPrimitive>>) {
	return (
		<ColorPickerEyeDropperPrimitive
			aria-label={ariaLabel}
			className={cn(
				buttonVariants({ variant: "outline", size: "icon" }),
				"data-unsupported:hidden",
				className,
			)}
			{...props}
		>
			<PipetteIcon aria-hidden />
		</ColorPickerEyeDropperPrimitive>
	);
}

/** Lists preset colors as one tab stop. Arrow keys move, and Enter or Space picks. */
function ColorPickerSwatches({
	className,
	...props
}: Named<Omit<ComponentProps<typeof ColorPickerSwatchesPrimitive>, "className">> & {
	className?: string;
}) {
	return (
		<ColorPickerSwatchesPrimitive
			className={cn("grid grid-cols-8 gap-1.5", className)}
			{...props}
		/>
	);
}

/** One preset. Pass `aria-label` when the color has a name of its own, such as "Ember". */
function ColorPickerSwatchItem({
	className,
	...props
}: Styled<ComponentProps<typeof ColorPickerSwatchItemPrimitive>>) {
	return (
		<ColorPickerSwatchItemPrimitive
			className={cn(
				colorSurface,
				swatchFill,
				"aspect-square min-w-6 cursor-pointer rounded-md border border-control-edge outline-offset-2 outline-foreground focus-visible:ring-3 focus-visible:ring-focus-halo focus-visible:outline-1 data-readonly:cursor-default data-selected:outline-2 data-disabled:cursor-not-allowed",
				// oxlint-disable-next-line shadcn/no-arbitrary-values -- `colorSurface` keeps the theme's ink in forced colors, where it can match the canvas; the system keyword cannot.
				"forced-colors:outline-[CanvasText]",
				className,
			)}
			{...props}
		/>
	);
}

export {
	ColorPicker,
	ColorPickerArea,
	ColorPickerEyeDropper,
	ColorPickerInput,
	ColorPickerSlider,
	ColorPickerSwatch,
	ColorPickerSwatches,
	ColorPickerSwatchItem,
};
