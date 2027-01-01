import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import * as d from "@/integrations/outline/foundations/fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { ShareSettings } from "./ShareSettings";

const meta = preview.meta({
	component: ShareSettings,
	args: examples.ShareSettings,
	decorators: [
		(Story) => (
			<PartStage name="ShareSettings">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		const label = canvas.getByText("Email subscriptions");
		const help = canvas.getByText(/Readers can subscribe/u);
		await expect(help).not.toBeVisible();
		await userEvent.click(label);
		await expect(help).toBeVisible();
		await userEvent.click(label);
		await expect(help).not.toBeVisible();
	},
});
export const Indexing = meta.story({ args: { indexing: true, subscriptions: true } });
export const Expires = meta.story({ args: { expires: d.reportDate } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
