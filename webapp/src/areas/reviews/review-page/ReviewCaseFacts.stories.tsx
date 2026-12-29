import { expect } from "storybook/test";

import preview from "#.storybook/preview";

import { ReviewCaseFacts } from "./ReviewCaseFacts";

const meta = preview.meta({ component: ReviewCaseFacts });

export const MissingSources = meta.story({
	args: {
		facts: {
			model: "Spruce",
			read: [{ source: "scm.pull-request.diff", read: 38, of: 40 }],
			agents: { asked: 25, failed: 1 },
			notCaptured: ["2 diagrams"],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Model: Spruce")).toBeVisible();
		await expect(canvas.getByText("Read 38 of 40 files")).toBeVisible();
		await expect(canvas.getByText("1 of 25 agents failed")).toBeVisible();
	},
});

export const NoRecordedFacts = meta.story({ args: { facts: undefined } });
