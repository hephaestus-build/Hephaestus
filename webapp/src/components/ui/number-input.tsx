import {
	NumberInput as NumberInputPrimitive,
	NumberInputControl as NumberInputControlPrimitive,
} from "@ui-sdk/react/number-input";
import type * as React from "react";

import { cn } from "cn";

const TYPED_DECIMALS = { maximumFractionDigits: 20 } satisfies Intl.NumberFormatOptions;

type Styled<P> = Omit<P, "className"> & { className?: string };

/**
 * A number that a person types or steps, kept as a `number`, with a locale format.
 *
 * **Use it** for a count, a limit or an amount of money. It steps with the arrow, Page, Home and End keys, and the mouse wheel never changes it.
 * **Not for** an identifier, a code or a value that is text with digits: use `Input`. Not for a choice among a few values: use `Select` or `SegmentedControl`.
 *
 * `onValueChange` hands over `number | null` (`null` is an empty field) and the change details, and a caller can refuse a change with `details.cancel()`.
 * Use `format` for a currency and `step` for the decimals, and read the amount from `onValueChange`, never from the text.
 *
 * A committed value is never changed: Enter or blur does not clamp it to `min` or `max` and does not round it to `step`, so the form can show its own error for 2000 in a field that allows 1000.
 * Leave `min` and `max` off such a field: the SDK ignores typed text outside them. Pass them only to bound the arrow, Page, Home and End keys.
 * Without them Home and End do nothing and ArrowDown goes below 0, so the caller's validation reports it.
 *
 * The field shows up to 20 decimals, so what was typed stays on screen (0.0049 is not shown as 0.005). A `format` that you pass replaces this default: set `maximumFractionDigits` in it.
 *
 * Do: put it in a `Field` for the label, the description and the error. Don't: hide the unit in the placeholder.
 *
 * [APG spin button](https://www.w3.org/WAI/ARIA/apg/patterns/spinbutton/) · [UI SDK](https://ui-sdk.dev/docs/components/number-input)
 */
function NumberInput({
	className,
	format = TYPED_DECIMALS,
	onValueChange,
	...props
}: Styled<React.ComponentProps<typeof NumberInputPrimitive>>) {
	return (
		<NumberInputPrimitive
			className={cn("min-w-0", className)}
			format={format}
			onValueChange={(value, details) => {
				// Committing the text would clamp it to `min` and `max` and snap it to `step`. The value
				// that the person typed already reached the caller, whose validation says what is wrong.
				if (details.reason === "input-commit") {
					details.cancel();
					return;
				}
				onValueChange?.(value, details);
			}}
			{...props}
		/>
	);
}

/** The text field of a `NumberInput`: it shows the formatted number and takes typing. */
function NumberInputControl({
	className,
	...props
}: Styled<React.ComponentProps<typeof NumberInputControlPrimitive>>) {
	return (
		<NumberInputControlPrimitive
			className={cn(
				"h-8 w-full min-w-0 rounded-lg border border-control-edge bg-transparent px-2.5 py-1 text-base tabular-nums transition-colors outline-none placeholder:text-muted-foreground focus-visible:border-ring focus-visible:ring-3 focus-visible:ring-focus-halo disabled:pointer-events-none disabled:cursor-not-allowed disabled:bg-input/50 disabled:opacity-50 aria-invalid:border-destructive aria-invalid:ring-3 aria-invalid:ring-destructive/20 md:text-sm dark:bg-input/30 dark:disabled:bg-input/80 dark:aria-invalid:border-destructive/50 dark:aria-invalid:ring-destructive/40",
				className,
			)}
			{...props}
		/>
	);
}

export { NumberInput, NumberInputControl };
