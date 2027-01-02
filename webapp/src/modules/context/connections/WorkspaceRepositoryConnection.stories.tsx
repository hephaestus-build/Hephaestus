import { expect, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { settledDrawerPanel } from "@/stories/overlay";

import { levelPath, levelTool, OverIntegrations } from "./connection-level-fixtures";
import { WorkspaceRepositoryConnection } from "./WorkspaceRepositoryConnection";

const tool = levelTool("GITHUB", "acme", { one: "repository", many: "repositories" });

/** The repository list waits for the connection to identify the organization. */
const meta = preview.meta({
	component: WorkspaceRepositoryConnection,
	tags: ["drawer-level"],
	parameters: {
		docs: isolatedDocs,
		layout: "fullscreen",
		router: { initialUrl: "/w/acme/admin/integrations" },
	},
	args: { level: { path: levelPath() }, tool },
	render: (args) => (
		<OverIntegrations tool={tool} level={args.level}>
			{(level) => <WorkspaceRepositoryConnection {...args} level={level} />}
		</OverIntegrations>
	),
});

export const Loading = meta.story({
	args: { loading: true },
	play: async () => {
		const panel = await settledDrawerPanel();
		await expect(within(panel).getByRole("heading", { level: 2 })).toHaveTextContent(
			"Loading GitHub…",
		);
		await expect(panel.querySelector('[data-slot="skeleton"]')).toBeVisible();
	},
});

export const Connected = meta.story({
	args: { account: "acme" },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("heading", { level: 2, name: "acme" })).toBeVisible();
	},
});
