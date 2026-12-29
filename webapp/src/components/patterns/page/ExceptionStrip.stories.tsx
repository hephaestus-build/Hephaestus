import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";
import { ExceptionStrip } from "./ExceptionStrip";

const groups = [
	{
		label: "Not signed in yet",
		count: 1,
		names: "Hugo Laurent",
		render: <a href="/w/orbit/people/manage?state=unclaimed" />,
	},
	{
		label: "Not in reviews",
		count: 2,
		names: "Nadia Petrova, Rosa Alvarez",
		render: <a href="/w/orbit/people/manage?state=excluded" />,
	},
	{ label: "No team", count: 0, render: <a href="/w/orbit/people/manage?team=none" /> },
];

const meta = preview.meta({
	component: ExceptionStrip,
	args: { groups },
});

export const People = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("link")).toHaveLength(2);
		await expect(
			canvas.getByRole("link", { name: /Not signed in yet Hugo Laurent/u }),
		).toHaveAttribute("href", "/w/orbit/people/manage?state=unclaimed");
		await expect(
			canvas.getByRole("link", { name: /Not in reviews 2 Nadia Petrova, Rosa Alvarez/u }),
		).toHaveAttribute("href", "/w/orbit/people/manage?state=excluded");
	},
});

export const WithoutNames = meta.story({
	args: {
		groups: [{ label: "No owner", count: 12, render: <a href="/admin/workspaces?owner=none" /> }],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "No owner 12" })).toHaveAttribute(
			"href",
			"/admin/workspaces?owner=none",
		);
	},
});

export const None = meta.story({
	args: { groups: groups.filter(({ count }) => count === 0) },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("list")).toBeNull();
	},
});

export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
export const Dark = meta.story({ globals: { theme: "dark" } });
