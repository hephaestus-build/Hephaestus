import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { InlineLink } from "@/components/ui/inline-link";
import { ItemGroup } from "@/components/ui/item";
import { split } from "@/stories/practices-across-the-workspace-story-data";

import { WorkspacePracticeRow } from "./WorkspacePracticeRow";

const name = "State how to verify the change";
const meta = preview.meta({
	component: WorkspacePracticeRow,
	parameters: { layout: "padded" },
	decorators: [
		(Story) => (
			<ItemGroup variant="outline" aria-label="Practices">
				<Story />
			</ItemGroup>
		),
	],
	args: {
		name,
		link: <InlineLink href="/w/orbit/practices/214">{name}</InlineLink>,
		description: "Give reviewers the steps they need to check your change.",
		split: split(2, 1, 3, 1),
	},
});

export const Member = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name })).toHaveAttribute(
			"href",
			"/w/orbit/practices/214",
		);
		await expect(canvas.getByRole("img")).toHaveAccessibleName(/^7 developers/u);
		await expect(canvas.queryByText("You")).toBeNull();
	},
});

export const SmallGroup = meta.story({
	args: { split: split(1, 0, 1, 0) },
	globals: { viewport: { value: "phone390" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("img")).toHaveAccessibleName(/^2 developers/u);
	},
});

export const Editing = meta.story({
	args: { selection: { checked: false, onChange: fn() } },
	globals: { theme: "dark" },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.queryByRole("img")).toBeNull();
		await userEvent.click(canvas.getByRole("checkbox", { name: `Choose ${name}` }));
		await expect(args.selection?.onChange).toHaveBeenCalledWith(true);
	},
});
