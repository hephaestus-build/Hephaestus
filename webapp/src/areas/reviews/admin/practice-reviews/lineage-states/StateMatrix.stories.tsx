import type { StoryContext } from "@storybook/react-vite";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import {
	LINEAGE_STATE_CASES,
	LINEAGE_STATE_GROUP_TITLES,
	type LineageStateCase,
	type LineageStateGroup,
} from "@/areas/reviews/admin/practice-reviews/lineage-state-fixtures";
import { ReviewLineageGraph } from "@/areas/reviews/admin/practice-reviews/ReviewLineageGraph";
import {
	DEFAULT_TRACE_DISPLAY,
	FULL_TRACE_DISPLAY,
	type TraceDisplay,
} from "@/areas/reviews/admin/practice-reviews/trace-display";
import { visibleText } from "@/test/dom";

const meta = preview.meta({
	parameters: { layout: "fullscreen" },
	tags: ["autodocs"],
});

const DISPLAY: Partial<Record<LineageStateGroup, TraceDisplay>> = {
	destination: FULL_TRACE_DISPLAY,
	delivery: FULL_TRACE_DISPLAY,
};

function Case({ entry, display }: { entry: LineageStateCase; display: TraceDisplay }) {
	return (
		<section
			aria-label={entry.title}
			data-state-case={entry.key}
			className="min-w-0 rounded-lg border bg-background p-3"
		>
			<h3 className="mb-2 text-sm font-semibold">{entry.title}</h3>
			<ReviewLineageGraph lineage={entry.lineage} defaultDisplay={display} review={entry.review} />
		</section>
	);
}

function Group({ group }: { group: LineageStateGroup }) {
	return (
		<section aria-label={LINEAGE_STATE_GROUP_TITLES[group]} className="space-y-3">
			<h2 className="text-base font-semibold">{LINEAGE_STATE_GROUP_TITLES[group]}</h2>
			<div className="grid grid-cols-[repeat(auto-fill,minmax(min(24rem,100%),1fr))] items-start gap-4">
				{LINEAGE_STATE_CASES[group].map((entry) => (
					<Case key={entry.key} entry={entry} display={DISPLAY[group] ?? DEFAULT_TRACE_DISPLAY} />
				))}
			</div>
		</section>
	);
}

/**
 * The verdict a reader sees for each state whose lifecycle or results the verdict itself tells apart.
 * The other states share a verdict and differ further down the path, which their own stories assert.
 */
const VERDICTS: Partial<Record<string, string>> = {
	queued: "This review waits in the queue and has recorded nothing yet.",
	running: "This review remains open and has recorded 2 observations so far.",
	complete:
		"This review completed after 9 min, and the one listed piece of feedback reached the developer.",
	failed:
		"This review failed after 9 min and recorded 1 observation, with no feedback listed here.",
	"timed-out": "This review failed after 20 min with nothing recorded.",
	cancelled: "This review was cancelled after 1 min with nothing recorded.",
	"no-review-listed": "This trace lists no review, so it cannot tell what a review did.",
	"not-met-silent":
		"This review completed after 9 min and recorded 3 observations, with no feedback listed here.",
	empty: "This review completed after 9 min and recorded no observation.",
};

function groupStory(group: LineageStateGroup) {
	return {
		render: () => (
			<div className="p-6">
				<Group group={group} />
			</div>
		),
		play: async ({ canvas, canvasElement }: StoryContext) => {
			const traces = canvas.getAllByRole("group", { name: "How this came about" });
			await expect(traces).toHaveLength(LINEAGE_STATE_CASES[group].length);
			for (const entry of LINEAGE_STATE_CASES[group]) {
				// Each state draws its own trace, which says in one sentence what became of the review
				// and ends its path.
				const section = canvasElement.querySelector(`[data-state-case="${entry.key}"]`);
				if (section === null) {
					throw new Error(`No case for ${entry.title}`);
				}
				await expect(traces.filter((trace) => section.contains(trace))).toHaveLength(1);
				// A glossary term keeps its closed tooltip in the page as `hidden`, so read what a reader sees.
				const verdictElement = section.querySelector("[data-trace-verdict]");
				const verdict = verdictElement === null ? undefined : visibleText(verdictElement);
				await expect(verdict).toMatch(/^[A-Z].*\.$/u);
				const expected = VERDICTS[entry.key];
				if (expected !== undefined) {
					await expect(verdict).toBe(expected);
				}
				await expect(section.querySelector('[data-step="end"]')).not.toBeNull();
			}
		},
	};
}

export const Review = meta.story(groupStory("review"));

export const Origin = meta.story(groupStory("origin"));

export const Item = meta.story(groupStory("item"));

export const Results = meta.story(groupStory("results"));

export const Destination = meta.story(groupStory("destination"));

export const Delivery = meta.story(groupStory("delivery"));

export const Volume = meta.story(groupStory("volume"));
