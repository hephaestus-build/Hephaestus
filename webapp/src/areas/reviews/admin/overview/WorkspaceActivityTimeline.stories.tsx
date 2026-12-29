import { fn } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";
import { WorkspaceActivityTimeline } from "./WorkspaceActivityTimeline";

const meta = preview.meta({
	component: WorkspaceActivityTimeline,
	decorators: [withStandardPage],
	args: {
		workspaceSlug: "orbit",
		range: "30d",
		onRangeChange: fn(),
		selection: undefined,
		onSelectionChange: fn(),
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const ReadError = meta.story({
	args: { state: { status: "error", error: { status: 503 }, pending: false, onRetry: fn() } },
});
