import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { withStandardPage } from "@/stories/decorators";

import { usageReport } from "./fixtures";
import { WorkspaceBudgetLines } from "./WorkspaceBudgetLines";
import { TwoPayers as Snapshot } from "./WorkspaceBudgetSnapshot.stories";

const meta = preview.meta({
	component: WorkspaceBudgetLines,
	decorators: [withStandardPage],
	args: { workspaceSlug: "acme", range: "7d", view: { status: "ready", report: usageReport() } },
});

export const SharedModels = meta.story();
export const TwoPayers = meta.story({
	args: { view: Snapshot.composed.args.view },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /Budget for/u })).toHaveAttribute(
			"href",
			"/w/acme/models/usage?range=7d",
		);
		await expect(canvas.getAllByRole("progressbar")).toHaveLength(2);
	},
});
export const Loading = meta.story({ args: { view: { status: "loading" } } });
export const ReadError = meta.story({
	args: {
		view: { status: "error", error: new Error("Unavailable"), pending: false, onRetry: fn() },
	},
});
