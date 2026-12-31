import preview from "#.storybook/preview";
import { Surface } from "@/integrations/outline/components/Surface";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { Avatar } from "./Avatar";

const meta = preview.meta({
	component: Avatar,
	args: examples.Avatar,
	decorators: [
		(Story) => (
			<Surface register="native">
				<Story />
			</Surface>
		),
	],
});
export const Default = meta.story();
export const Unavailable = meta.story({ args: { person: null } });
export const Cluster = meta.story({
	args: { person: { id: "crew", name: "👨🏽‍🚀 Crew", color: "blue" } },
});

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
