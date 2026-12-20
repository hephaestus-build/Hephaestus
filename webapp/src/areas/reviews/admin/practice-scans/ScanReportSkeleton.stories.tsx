import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";

import { ScanReportSkeleton } from "./ScanReportSkeleton";

const meta = preview.meta({
	component: ScanReportSkeleton,
	parameters: { layout: "fullscreen" },
	decorators: [withStandardPage],
	tags: ["autodocs"],
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Loading scan report")).toHaveClass("sr-only");
	},
});
