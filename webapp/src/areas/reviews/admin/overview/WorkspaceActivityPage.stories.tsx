import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";
import { WorkspaceActivityPage } from "./WorkspaceActivityPage";

const meta = preview.meta({
	component: WorkspaceActivityPage,
	decorators: [withStandardPage],
	args: {
		workspaceSlug: "orbit",
		range: "30d",
		onRangeChange: fn(),
		selection: undefined,
		onSelectionChange: fn(),
		overviewLink: <a href="#overview" />,
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const ReadError = meta.story({
	args: { state: { status: "error", error: { status: 503 }, pending: false, onRetry: fn() } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Back to Overview" })).toHaveAttribute(
			"href",
			"#overview",
		);
	},
});
