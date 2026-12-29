import { DateInput as DateInputPrimitive, DateInputSegment } from "@ui-sdk/react/date-input";
import type * as React from "react";

import { partClass } from "@/components/ui/part-class";
import { linkedSegments, segmentedEntry } from "@/components/ui/segmented-entry";

/**
 * A calendar day that a person types one part at a time, kept as an ISO string such as `2026-11-02`, in the order of the person's locale.
 *
 * **Use it** for a day that people know by heart, such as a window or an expiry.
 * **Not for** a day that people choose by browsing a month. Use Calendar in a Popover for that. Use TimeInput for a clock time.
 *
 * `onValueChange` hands over `string | null` and the change details. It reports `null` until every part holds a number, and again when one is erased. A caller can refuse a change with `details.cancel()`.
 * Keep your own empty value (`""`) at the boundary: pass `value={draft || null}` and store `next ?? ""`.
 *
 * A date outside `min` or `max` is marked invalid and kept as typed. The SDK never clamps it, so the form shows its own error.
 *
 * Do: put it in a `Field` for the label, the description and the error. Don't: use it for a date and time: pass `granularity` only when the API takes one.
 *
 * [APG spin button](https://www.w3.org/WAI/ARIA/apg/patterns/spinbutton/) · [UI SDK](https://ui-sdk.dev/docs/react/components/date-input)
 */
function DateInput({
	className,
	firstSegmentId,
	children,
	...props
}: React.ComponentProps<typeof DateInputPrimitive> & {
	/** Target of a link from a form error. */
	firstSegmentId?: string;
}) {
	return (
		<DateInputPrimitive dir="ltr" className={partClass(segmentedEntry, className)} {...props}>
			{firstSegmentId === undefined ? children : linkedSegments(DateInputSegment, firstSegmentId)}
		</DateInputPrimitive>
	);
}

export { DateInput };
