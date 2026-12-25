import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { WorkspaceFailedEventsNotice } from "./WorkspaceFailedEventsNotice";

const meta = preview.meta({
	component: WorkspaceFailedEventsNotice,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: { workspaceSlug: "acme" },
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Review failed events" })).toHaveAttribute(
			"href",
			"/w/acme/admin/integrations/failed-events",
		);
	},
});
