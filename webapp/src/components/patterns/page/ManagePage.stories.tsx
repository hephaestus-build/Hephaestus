import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";
import { ManageButton, ManagePage } from "./ManagePage";
import { PageHeader } from "./PageHeader";

const meta = preview.meta({
	component: ManagePage,
	subcomponents: { ManageButton },
	decorators: [withStandardPage],
	parameters: { layout: "fullscreen" },
	args: {
		title: "Manage people",
		backTo: { name: "People", render: <a href="/w/orbit/people?team=21" /> },
		children: <p className="text-sm">No people match the filters.</p>,
	},
});

export const List = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Back to People" })).toHaveAttribute(
			"href",
			"/w/orbit/people?team=21",
		);
		await expect(canvas.getByRole("heading", { level: 1, name: "Manage people" })).toBeVisible();
	},
});

export const Record = meta.story({
	args: {
		title: "Manage Alex Rivera",
		backTo: { name: "Alex Rivera", render: <a href="/w/orbit/people/7" /> },
		width: "focused",
		children: <p className="text-sm">Alex Rivera left the workspace.</p>,
	},
});

export const Reading = meta.story({
	render: () => (
		<PageHeader
			title="People"
			actions={<ManageButton render={<a href="/w/orbit/people/manage" />} />}
		/>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Manage" })).toHaveAttribute(
			"href",
			"/w/orbit/people/manage",
		);
	},
});

export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: Record.input.args,
	play: async () => {
		await expectNoPageOverflow();
	},
});
export const Dark = meta.story({ globals: { theme: "dark" } });
