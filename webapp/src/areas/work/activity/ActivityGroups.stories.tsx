import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { merge, pull } from "@/stories/integrations/examples";
import { ActivityGroups } from "./ActivityGroups";

const meta = preview.meta({
	component: ActivityGroups,
	args: { children: (_, label) => <p>Changes in {label}</p> },
});
export const BothTools = meta.story({
	args: { state: { status: "ready", groups: [{ source: pull }, { source: merge }] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Changes in GitHub")).toBeVisible();
		await expect(canvas.getByText("Changes in GitLab")).toBeVisible();
	},
});
export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const LoadError = meta.story({
	args: {
		state: { status: "error", error: new Error("Unavailable"), onRetry: fn(), pending: false },
	},
});
export const Empty = meta.story({ args: { state: { status: "ready", groups: [] } } });
