import { HistoryIcon } from "lucide-react";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { FEEDBACK_DESTINATION_DEFS } from "@/components/practice-vocabulary/feedback-destination-defs";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import {
	REVIEW_STATUS_DEFS,
	REVIEW_JOB_PROCESSING_DEFS,
} from "@/components/practice-vocabulary/review-status-defs";
import { SEVERITY_DEFS } from "@/components/practice-vocabulary/severity-defs";
import { StatusGallery } from "@/stories/status-gallery";
import { definitionFor, type StatusDef } from "./status-def";
import { StatusBadge } from "./StatusBadge";

/** A label as long as the longest that a registry holds, so the two long-label stories have one to lay out. */
const LONG_LABEL_DEF: StatusDef = {
	label: "Based on earlier reviews, the criteria might have changed",
	icon: HistoryIcon,
	badgeVariant: "outline",
	description: "This standing includes earlier observations.",
};

/**
 * Every status on the practice-review screens renders through this one badge, reading an entry from
 * the registry for its enum. Nothing else may hold words, a colour or an icon for an enum value.
 *
 * The galleries below are where the two registry rules are checkable by eye: badge variants
 * collapse, so the icon is the channel left when colour is unavailable, and within one enum no two
 * entries may share an icon. The registries of one area have their gallery in that area's
 * `vocabulary/status-registries.stories.tsx`.
 */
const meta = preview.meta({
	component: StatusBadge,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: { def: OUTCOME_DEFS.MET },
});

export const Default = meta.story();

/** A newer server supplied a value that this build does not yet recognize. */
export const UnknownServerValue = meta.story({
	args: { def: definitionFor(OUTCOME_DEFS, "FUTURE_OUTCOME") },
	play: ({ canvas }) => {
		canvas.getByText("Unknown");
	},
});

/** Every registry at once — where a new entry reusing another's icon becomes visible. */
export const EveryRegistry = meta.story({
	render: (args: { def: StatusDef }) => (
		<div className="space-y-6">
			<StatusGallery heading="Destination" defs={FEEDBACK_DESTINATION_DEFS} />
			<StatusGallery heading="Outcome" defs={OUTCOME_DEFS} />
			<StatusGallery heading="Severity" defs={SEVERITY_DEFS} />
			<StatusGallery heading="Review status" defs={REVIEW_STATUS_DEFS} />
			<StatusGallery heading="Job processing" defs={REVIEW_JOB_PROCESSING_DEFS} />
			<section className="space-y-2">
				<h3 className="text-sm font-semibold">Selected in Controls</h3>
				<StatusBadge def={args.def} />
			</section>
		</div>
	),
	play: async ({ canvas }) => {
		canvas.getByText("On the work");
		canvas.getByText("Not met");
		canvas.getByText("Processing failed");
	},
});

/** A label is prose, so it can be long: the badge truncates rather than opening a table column. */
export const LongLabelTruncates = meta.story({
	args: { def: LONG_LABEL_DEF },
	render: (args: { def: StatusDef }) => (
		<div className="w-40 border p-2">
			<StatusBadge def={args.def} />
		</div>
	),
});

/**
 * `wrap`, for a label whose words are the whole message: in a narrow column it wraps onto a second
 * line instead of being cut.
 */
export const LongLabelWraps = meta.story({
	args: { def: LONG_LABEL_DEF },
	render: (args: { def: StatusDef }) => (
		<div className="w-40 border p-2">
			<StatusBadge wrap def={args.def} />
		</div>
	),
	play: async ({ canvas }) => {
		const words = canvas.getByText(LONG_LABEL_DEF.label);
		// Nothing is cut: the whole label is laid out, not ended in an ellipsis.
		await expect(words.scrollWidth).toBeLessThanOrEqual(words.clientWidth);
		await expect(getComputedStyle(words).textOverflow).not.toBe("ellipsis");
	},
});
