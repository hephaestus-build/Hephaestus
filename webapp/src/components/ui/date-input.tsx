import { DateInput as DateInputPrimitive } from "@ui-sdk/react/date-input";
import type * as React from "react";

import { cn } from "cn";

type DateInputProps = Omit<React.ComponentProps<typeof DateInputPrimitive>, "className"> & {
	className?: string;
};

/**
 * A calendar day that a person types one part at a time, kept as an ISO string such as `2026-11-02`, in the order of the person's locale.
 *
 * **Use it** for a day that people know by heart, such as a window or an expiry.
 * **Not for** a day that people choose by browsing a month. Use a calendar for that. Not for a time of day either.
 *
 * `onValueChange` hands over `string | null` and the change details. It reports `null` until every part holds a number, and again when one is erased. A caller can refuse a change with `details.cancel()`.
 * Keep your own empty value (`""`) at the boundary: pass `value={draft || null}` and store `next ?? ""`.
 *
 * A date outside `min` or `max` is marked invalid and kept as typed. The SDK never clamps it, so the form shows its own error.
 *
 * Do: put it in a `Field` for the label, the description and the error. Don't: use it for a date and time: pass `granularity` only when the API takes one.
 *
 * [APG spin button](https://www.w3.org/WAI/ARIA/apg/patterns/spinbutton/) · [UI SDK](https://ui-sdk.dev/docs/components/date-input)
 */
function DateInput({ className, ...props }: DateInputProps) {
	return (
		<DateInputPrimitive
			className={cn(
				"flex h-8 w-full min-w-0 items-center rounded-lg border border-control-edge bg-transparent px-2.5 py-1 text-base tabular-nums transition-colors outline-none focus-within:border-ring focus-within:ring-3 focus-within:ring-focus-halo data-[disabled]:pointer-events-none data-[disabled]:cursor-not-allowed data-[disabled]:bg-input/50 data-[disabled]:opacity-50 data-[invalid]:border-destructive data-[invalid]:ring-3 data-[invalid]:ring-destructive/20 md:text-sm dark:bg-input/30 dark:data-[disabled]:bg-input/80 dark:data-[invalid]:border-destructive/50 dark:data-[invalid]:ring-destructive/40 [&_[data-slot=date-input-segment]]:rounded-sm [&_[data-slot=date-input-segment]]:bg-transparent [&_[data-slot=date-input-segment]]:text-center [&_[data-slot=date-input-segment]]:outline-none [&_[data-slot=date-input-segment]]:focus:bg-accent [&_[data-slot=date-input-segment]]:focus:text-accent-foreground [&_[data-slot=date-input-segment][data-empty]]:text-muted-foreground [&_[data-slot=date-input-segment][data-type=literal]]:text-muted-foreground",
				className,
			)}
			{...props}
		/>
	);
}

export { DateInput };
