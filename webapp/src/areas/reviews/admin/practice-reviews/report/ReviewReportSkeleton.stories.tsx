import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";

import { ReviewReportSkeleton } from "./ReviewReportSkeleton";

const meta = preview.meta({
	component: ReviewReportSkeleton,
	parameters: { layout: "fullscreen" },
	decorators: [withStandardPage],
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Loading report")).toHaveClass("sr-only");
	},
});

export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
