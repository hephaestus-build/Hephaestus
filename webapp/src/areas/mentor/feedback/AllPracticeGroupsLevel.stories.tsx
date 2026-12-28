import { expect, fn, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import { ALL_PRACTICE_GROUPS_LEVEL } from "@/components/practice-vocabulary/practice-profile-address";
import { withPageBehind, withProvider } from "@/stories/decorators";
import { InLevelStack } from "@/stories/level-stack";
import { settledDrawerPanel } from "@/stories/overlay";
import { PracticeGroupsTableExample } from "@/stories/practice-profile-levels";

import { AllPracticeGroupsLevel } from "./AllPracticeGroupsLevel";

/**
 * Every practice group as a level over the practice profile. The route draws the table into it;
 * the table's own states are drawn under the level's header, which stays whatever the table shows.
 */
const meta = preview.meta({
	component: AllPracticeGroupsLevel,
	parameters: { docs: isolatedDocs, layout: "fullscreen" },
	decorators: [withPageBehind, withProvider("GITHUB")],
	tags: ["drawer-level"],
	args: {
		path: { behind: [{ label: "Practice profile", depth: 0 }], onClose: fn() },
		children: <PracticeGroupsTableExample />,
	},
	argTypes: { path: { control: false }, children: { control: false } },
	render: (args) => (
		<InLevelStack entry={ALL_PRACTICE_GROUPS_LEVEL} path={args.path}>
			{(level) => <AllPracticeGroupsLevel {...args} {...level} />}
		</InLevelStack>
	),
});

const TABLE = { name: "All practice groups" } as const;

export const Default = meta.story({
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("heading", { level: 2 })).toHaveTextContent("All practice groups");
		await expect(panel.getByRole("table", TABLE)).not.toHaveAttribute("aria-busy");
	},
});

/** The header stands, and the table draws its own shape while the standings load. */
export const Loading = meta.story({
	args: { children: <PracticeGroupsTableExample state={{ status: "loading" }} /> },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("heading", { level: 2 })).toHaveTextContent("All practice groups");
		await expect(panel.getByRole("table", TABLE)).toHaveAttribute("aria-busy", "true");
	},
});

const retryGroups = fn();

export const LoadFailed = meta.story({
	args: {
		children: (
			<PracticeGroupsTableExample
				groups={[]}
				state={{ status: "error", pending: false, error: { status: 503 }, onRetry: retryGroups }}
			/>
		),
	},
	play: async ({ userEvent }) => {
		const panel = within(await settledDrawerPanel());
		panel.getByText("We could not load your practice groups");
		await userEvent.click(panel.getByRole("button", { name: "Retry" }));
		await expect(retryGroups).toHaveBeenCalledTimes(1);
	},
});
