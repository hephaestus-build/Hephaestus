import preview from "#.storybook/preview";
import { PageIcon } from "@/integrations/outline/examples/CollectionTree";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import * as d from "@/integrations/outline/foundations/fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";

const meta = preview.meta({
	component: PageIcon,
	args: examples.PageIcon,
	decorators: [
		(Story) => (
			<PartStage name="PageIcon">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const Empty = meta.story({ args: { page: { title: "", empty: true } } });
export const Emoji = meta.story({ args: { page: d.ferry } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
