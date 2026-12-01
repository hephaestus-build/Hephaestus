import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "~/components/common/Button";
import { Card } from "~/components/common/Card";

const meta = preview.meta({
	component: Card,
	tags: ["autodocs"],
	args: {
		title: "Sites",
		description: "The practice review appears only on the sites you allow.",
		children: <p className="text-sm">Content</p>,
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("region", { name: "Sites" })).toBeVisible();
	},
});

export const WithAction = meta.story({
	args: {
		action: (
			<Button size="sm" variant="outline">
				Refresh
			</Button>
		),
	},
});

export const Untitled = meta.story({
	args: { title: undefined, description: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("heading")).toBeNull();
	},
});
