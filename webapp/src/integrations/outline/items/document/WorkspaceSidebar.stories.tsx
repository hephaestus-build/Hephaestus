import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { WorkspaceSidebar } from "@/integrations/outline/examples/CollectionTree";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import * as d from "@/integrations/outline/foundations/fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";

const meta = preview.meta({
	component: WorkspaceSidebar,
	args: examples.WorkspaceSidebar,
	decorators: [
		(Story) => (
			<PartStage name="WorkspaceSidebar">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const NoDrafts = meta.story({ args: { drafts: 0 } });
export const NewWorkspace = meta.story({ args: { starred: [], collections: [], drafts: 0 } });

export const StarredSection = meta.story({
	args: { collections: [] },
	play: async ({ canvas, userEvent }) => {
		const section = canvas.getByText("Starred");
		const row = canvas.getByText(d.crossings.title);
		await expect(row).toBeVisible();
		await userEvent.click(section);
		await expect(row).not.toBeVisible();
		await userEvent.click(section);
		await expect(row).toBeVisible();
	},
});
export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
