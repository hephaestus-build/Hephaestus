import { expect, fn } from "storybook/test";

import preview from "#.storybook/preview";
import { withStandardPage } from "@/stories/decorators";
import { workspaceOverviewSections } from "@/stories/workspace-overview-sections";
import { healthy } from "./overview-fixtures";

import { WorkspaceOverviewPage } from "./WorkspaceOverviewPage";

const meta = preview.meta({
	component: WorkspaceOverviewPage,
	decorators: [withStandardPage],
	parameters: { layout: "fullscreen", chromatic: { viewports: [390, 1440] } },
	args: { workspaceSlug: "orbit", state: { status: "ready", overview: healthy }, onRetry: fn() },
});

/** The complete page with an active queue and a practice update. Setup stays beside the title when complete.
 * Choose a date on any chart to compare reviews, results and feedback for that day.
 */
export const FullOverview = meta.story({
	args: {
		...workspaceOverviewSections("orbit"),
		state: {
			status: "ready",
			overview: {
				...healthy,
				integrations: { connected: ["GITHUB"], faults: [] },
				practiceUpdates: { total: 1, name: "Describe what changed and why" },
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Review update" })).toBeVisible();
		await expect(canvas.getByRole("list", { name: "Feedback by delivery" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Integrations" })).toBeVisible();
		await expect(canvas.getByText("Setup complete")).toBeVisible();
		await expect(canvas.getByText("AI spend")).toBeVisible();
		await expect(canvas.getByRole("heading", { name: "Now" })).toBeVisible();
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });

export const ReadError = meta.story({
	args: { state: { status: "error", error: { status: 503 } } },
});
