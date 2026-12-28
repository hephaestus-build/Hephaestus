import { TimeInput as TimeInputPrimitive, TimeInputSegment } from "@ui-sdk/react/time-input";
import type { ComponentProps } from "react";

import { partClass } from "@/components/ui/part-class";
import { linkedSegments, segmentedEntry } from "@/components/ui/segmented-entry";

/**
 * A time of day that a person types one part at a time, kept as a 24-hour string such as `14:30`.
 *
 * **Use it** for a clock time that people know, such as when a summary goes out.
 * **Not for** a duration such as 90 minutes: use `NumberInput` with its unit. Not for a day: use `DateInput` or `DatePicker`.
 *
 * It shows the clock of the locale. Set `hourCycle` to 12 or 24 only when the setting names a clock, and `granularity` to show seconds or the hour alone.
 * The value has no time zone, so name the zone in the label or the description.
 *
 * `onValueChange` reports a time when every part holds something, and `null` when a part is erased.
 * A time outside `min` or `max` stays as typed and is marked invalid, so the form can say why.
 *
 * Do: put it in a `Field`, whose label names the group. Don't: preselect a time that nobody chose.
 *
 * [APG spin button](https://www.w3.org/WAI/ARIA/apg/patterns/spinbutton/) · [UI SDK](https://ui-sdk.dev/docs/react/components/time-input)
 */
function TimeInput({
	className,
	firstSegmentId,
	children,
	...props
}: ComponentProps<typeof TimeInputPrimitive> & {
	/** Target of a link from a form error. */
	firstSegmentId?: string;
}) {
	return (
		<TimeInputPrimitive
			// A clock time reads from the hour to the minute on a right-to-left page too.
			dir="ltr"
			className={partClass(segmentedEntry, className)}
			{...props}
		>
			{firstSegmentId === undefined ? children : linkedSegments(TimeInputSegment, firstSegmentId)}
		</TimeInputPrimitive>
	);
}

export { TimeInput };
