import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import * as d from "@/integrations/outline/foundations/fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { CollectionTree } from "./CollectionTree";

const meta = preview.meta({
	component: CollectionTree,
	args: examples.CollectionTree,
	decorators: [
		(Story) => (
			<PartStage name="CollectionTree">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		const quay = canvas.getByText("West Quay");
		const dock = canvas.getByText("Dock B");
		await expect(dock).not.toBeVisible();
		await userEvent.click(quay);
		await expect(dock).toBeVisible();
		await userEvent.click(quay);
		await expect(dock).not.toBeVisible();
		canvas.getByText("Current page");
	},
});
export const Hover = meta.story({ args: { showDisclosure: true } });
export const Collapsed = meta.story({ args: { collections: [d.field] } });
export const BeforeMove = meta.story({ args: { collections: [d.beforeMove] } });
export const Empty = meta.story({ args: { collections: [] } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
