import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { bundledGuidance, bundledPractice } from "@/stories/practice-guidance-story-mock-data";
import { precedes } from "@/test/dom";

import { PracticeGuidance } from "./PracticeGuidance";
import type { PracticeGuidanceState } from "./PracticeIntro";

const ready = { status: "ready", ...bundledGuidance } satisfies PracticeGuidanceState;

const GUIDE_HEADING = /^Practice guide · \d+ min read$/u;

/**
 * What explains a practice, as a practice's level holds it in its Guide tab: why it matters with its
 * picture under "At a glance", then its guide. The introduction's own loading and failed picture are
 * `PracticeIntro`'s stories.
 */
const meta = preview.meta({
	component: PracticeGuidance,
	parameters: { layout: "padded" },
	args: { words: bundledPractice, guidance: ready },
	argTypes: {
		// A discriminated union renders as a free-text box, which cannot produce a valid value.
		guidance: { control: false },
	},
	tags: ["autodocs"],
});

/** "At a glance" leads with the introduction and its picture; the guide follows, each with its read time. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		const glance = canvas.getByRole("heading", { level: 3, name: /^At a glance · \d+ min read$/u });
		const guide = canvas.getByRole("heading", { level: 3, name: GUIDE_HEADING });
		await expect(precedes(glance, guide)).toBe(true);
		await expect(canvas.getByRole("region", { name: "Introduction" })).toBeVisible();
	},
});

/** A sentence about the practice, such as why it has no standing, leads the guidance. */
export const WithNote = meta.story({
	args: { note: "The observations that count say that it did not apply to your work." },
	play: async ({ canvas, args }) => {
		const note = canvas.getByText(args.note ?? "");
		await expect(
			precedes(note, canvas.getByRole("heading", { level: 3, name: /^At a glance/u })),
		).toBe(true);
	},
});

/** A practice with a picture and no guide: the introduction alone. */
export const WithoutGuide = meta.story({
	args: { guidance: { ...ready, guide: null } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("region", { name: "Introduction" })).toBeVisible();
		await expect(canvas.queryByRole("heading", { name: GUIDE_HEADING })).toBeNull();
	},
});

/** No lead and no picture: the caption keeps its own label, with no "At a glance" over it. */
export const CaptionOnly = meta.story({
	args: {
		words: { ...bundledPractice, whyItMatters: null },
		guidance: { ...ready, visual: null, guide: null },
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("heading", { name: /^At a glance/u })).toBeNull();
	},
});

/** The guidance is on its way: the words show at once, and the picture's area waits. */
export const Loading = meta.story({
	args: { guidance: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(bundledPractice.whyItMatters)).toBeVisible();
		await expect(canvas.queryByRole("heading", { name: GUIDE_HEADING })).toBeNull();
	},
});
