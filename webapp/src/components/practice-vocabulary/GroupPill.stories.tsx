import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { GroupPill } from "./GroupPill";

const meta = preview.meta({
	component: GroupPill,
	parameters: { layout: "centered" },
	args: { slug: "review-ready-work", name: "Review-ready work" },
	tags: ["autodocs"],
});

export const Default = meta.story();

export const Sizes = meta.story({
	render: (args) => (
		<div className="flex items-center gap-3">
			<GroupPill {...args} size="sm" />
			<GroupPill {...args} size="md" />
			<GroupPill {...args} size="lg" />
		</div>
	),
});

export const Unassigned = meta.story({
	args: { slug: undefined, name: undefined },
});

export const Announced = meta.story({
	args: { srLabel: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Review-ready work")).toHaveClass("sr-only");
		await expect(canvas.getByTitle("Review-ready work")).not.toHaveAttribute("aria-hidden");
	},
});

export const DarkMode = meta.story({
	globals: { theme: "dark" },
});
