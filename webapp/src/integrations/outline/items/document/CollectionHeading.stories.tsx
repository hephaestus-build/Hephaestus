import preview from "#.storybook/preview";
import { CollectionHeading } from "@/integrations/outline/examples/CollectionTree";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import * as d from "@/integrations/outline/foundations/fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";

const meta = preview.meta({
	component: CollectionHeading,
	args: examples.CollectionHeading,
	decorators: [
		(Story) => (
			<PartStage name="CollectionHeading">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const One = meta.story({ args: { collection: { ...d.field, documentCount: 1 } } });
export const Empty = meta.story({
	args: { collection: { ...d.field, documentCount: 0, description: null } },
});

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
