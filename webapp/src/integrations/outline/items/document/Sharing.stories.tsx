import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import * as d from "@/integrations/outline/foundations/fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { Sharing } from "./Sharing";

const meta = preview.meta({
	component: Sharing,
	args: examples.Sharing,
	decorators: [
		(Story) => (
			<PartStage name="Sharing">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const AllMembers = meta.story({ args: { audience: { permission: "Can edit" } } });
export const NoDirectMembers = meta.story({ args: { members: [] } });
export const Private = meta.story({ args: { access: { state: "private" } } });
export const Inherited = meta.story({ args: { access: d.inherited } });
export const NestedExcluded = meta.story({
	args: { access: { ...d.publicLink, excludeChildren: true } },
});

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
