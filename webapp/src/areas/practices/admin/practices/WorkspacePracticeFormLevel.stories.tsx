import { expect, fn, screen } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import { withPageBehind } from "@/stories/decorators";
import { InLevelStack } from "@/stories/level-stack";
import { settledDrawerPanel } from "@/stories/overlay";

import { WorkspacePracticeFormLevel } from "./WorkspacePracticeFormLevel";

// The form inside the level is `WorkspacePracticeForm.stories.tsx`; this file pins the header.

const meta = preview.meta({
	component: WorkspacePracticeFormLevel,
	parameters: { docs: isolatedDocs, layout: "fullscreen" },
	decorators: [withPageBehind],
	tags: ["drawer-level"],
	args: {
		creating: false,
		path: { behind: [{ label: "Practice setup", depth: 0 }], onClose: fn() },
		children: null,
	},
	argTypes: { path: { control: false }, children: { control: false } },
	render: (args) => (
		<InLevelStack entry={{ kind: "practice-edit", id: "explain-the-change" }} path={args.path}>
			{(level) => <WorkspacePracticeFormLevel {...args} {...level} />}
		</InLevelStack>
	),
});

export const Editing = meta.story({
	play: async () => {
		await settledDrawerPanel();
		await expect(screen.getByText(/Update this practice’s review rules/u)).toBeVisible();
	},
});

export const Creating = meta.story({
	args: { creating: true },
	play: async () => {
		await settledDrawerPanel();
		await expect(screen.getByText(/Define a way of working/u)).toBeVisible();
	},
});
