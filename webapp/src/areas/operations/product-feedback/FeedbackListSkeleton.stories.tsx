import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { FeedbackListSkeleton } from "./FeedbackListSkeleton";

const meta = preview.meta({ component: FeedbackListSkeleton });

export const Loading = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("list", { name: "Loading reports", busy: true })).toBeVisible();
		await expect(canvas.queryByRole("listitem")).toBeNull();
	},
});
