import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import * as d from "@/integrations/outline/foundations/fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { Contributors } from "./Contributors";

const meta = preview.meta({
	component: Contributors,
	args: examples.Contributors,
	decorators: [
		(Story) => (
			<PartStage name="Contributors">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const Permissions = meta.story({
	args: { members: d.permissions, title: "People and groups", permissions: true },
});
export const Members = meta.story({ args: { members: d.team, title: "Users" } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
