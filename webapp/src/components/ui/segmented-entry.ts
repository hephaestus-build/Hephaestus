import type { DateInputSegment, DateInputState } from "@ui-sdk/react/date-input";
import { createElement } from "react";

/** The active segment has its own fill. A browser selection must not cover the digits. */
const segmentedEntry =
	"field-surface flex h-9 w-full min-w-0 cursor-text items-center rtl:justify-end px-2.5 text-base tabular-nums transition-colors focus-within:border-ring focus-within:ring-2 focus-within:ring-focus-halo aria-invalid:border-destructive data-disabled:pointer-events-none data-disabled:bg-input/50 data-disabled:opacity-50 data-[invalid]:border-destructive pointer-fine:text-sm dark:data-disabled:bg-input/80 entry-segments";

/** A fragment link must land on the first editable part in the current locale. */
function linkedSegments(Segment: typeof DateInputSegment, firstSegmentId: string) {
	return ({ segments }: DateInputState) => {
		const first = segments.find((segment) => segment.editable);
		return segments.map((segment) =>
			createElement(Segment, {
				key: segment.key,
				segment,
				id: segment === first ? firstSegmentId : undefined,
			}),
		);
	};
}

export { linkedSegments, segmentedEntry };
