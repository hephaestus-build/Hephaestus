import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { Avatar } from "./Avatar";

const meta = preview.meta({
	component: Avatar,
	args: examples.Avatar,
	decorators: [
		(Story) => (
			<PartStage name="Avatar">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const Unavailable = meta.story({ args: { person: null } });
export const Cluster = meta.story({
	args: { person: { id: "crew", name: "👨🏽‍🚀 Crew", color: "blue" } },
});

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
