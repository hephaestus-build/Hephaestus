import { expect, fn, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import { ada } from "@/stories/activity-story-data";
import { withPageBehind } from "@/stories/decorators";
import { InLevelStack } from "@/stories/level-stack";
import { settledDrawerPanel } from "@/stories/overlay";

import { PersonActivityHeader } from "./PersonActivityHeader";

const meta = preview.meta({
	component: PersonActivityHeader,
	parameters: { docs: isolatedDocs, layout: "fullscreen" },
	decorators: [withPageBehind],
	args: {
		path: { behind: [{ label: "Activity", depth: 0 }], onClose: fn() },

		person: ada,
	},
	argTypes: { path: { control: false }, person: { control: false } },
	render: (args) => (
		<InLevelStack entry={{ kind: "person", id: "ada" }} path={args.path}>
			{(level) => <PersonActivityHeader {...args} {...level} />}
		</InLevelStack>
	),
});

export const Default = meta.story({
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("heading", { level: 2, name: /Ada Lovelace/u })).toHaveTextContent(
			"Ada Lovelace",
		);
		await expect(panel.getByRole("link", { name: /Ada Lovelace.*ada.*GitHub/u })).toHaveAttribute(
			"href",
			"https://github.com/ada",
		);
	},
});

export const Loading = meta.story({
	args: { person: undefined, loading: true },
	play: async () => {
		const panel = await settledDrawerPanel();
		await expect(within(panel).getByRole("heading", { level: 2 })).toHaveTextContent(
			"Loading person…",
		);
		await expect(panel.querySelectorAll('[data-slot="skeleton"]').length).toBeGreaterThan(0);
	},
});

export const PersonNotFound = meta.story({
	args: { person: undefined },
	play: async () => {
		const panel = await settledDrawerPanel();
		await expect(within(panel).getByRole("heading", { level: 2 })).toHaveTextContent("Person");
		await expect(panel.querySelectorAll('[data-slot="skeleton"]').length).toBe(0);
	},
});

export const Unavailable = meta.story({
	args: { person: { login: "ada", reference: { availability: "UNAVAILABLE" } } },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("heading", { name: "Work unavailable" })).toBeVisible();
		await expect(panel.queryByRole("link")).not.toBeInTheDocument();
	},
});
