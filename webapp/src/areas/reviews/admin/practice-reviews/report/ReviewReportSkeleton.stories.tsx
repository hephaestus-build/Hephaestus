import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";

import { ReviewReportSkeleton } from "./ReviewReportSkeleton";

const meta = preview.meta({
	component: ReviewReportSkeleton,
	parameters: { layout: "fullscreen" },
	decorators: [withStandardPage],
	tags: ["autodocs"],
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Loading report")).toHaveClass("sr-only");
	},
});
