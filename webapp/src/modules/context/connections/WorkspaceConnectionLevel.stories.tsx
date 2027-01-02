import { expect, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { settledDrawerPanel } from "@/stories/overlay";

import { levelPath, levelTool, OverIntegrations } from "./connection-level-fixtures";
import { WorkspaceConnectionLevel } from "./WorkspaceConnectionLevel";

const tool = levelTool("SLACK", "Acme", { one: "channel", many: "channels" }, { family: "CHAT" });

/** The drawer keeps the name of the tool while it gets the team name. */
const meta = preview.meta({
	component: WorkspaceConnectionLevel,
	tags: ["drawer-level"],
	parameters: {
		docs: isolatedDocs,
		layout: "fullscreen",
		router: { initialUrl: "/w/acme/admin/integrations" },
	},
	args: { level: { path: levelPath() }, tool },
	render: (args) => (
		<OverIntegrations tool={tool} level={args.level}>
			{(level) => <WorkspaceConnectionLevel {...args} level={level} />}
		</OverIntegrations>
	),
});

export const Loading = meta.story({
	args: { loading: true },
	play: async () => {
		const panel = await settledDrawerPanel();
		await expect(within(panel).getByRole("heading", { level: 2 })).toHaveTextContent(
			"Loading Slack…",
		);
		await expect(panel.querySelector('[data-slot="skeleton"]')).toBeVisible();
	},
});

export const Connected = meta.story({
	args: { account: "Acme" },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("heading", { level: 2, name: "Acme" })).toBeVisible();
	},
});
