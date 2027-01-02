import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import * as d from "@/integrations/outline/foundations/fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { DocumentNotice } from "./DocumentRow";

const meta = preview.meta({
	component: DocumentNotice,
	args: examples.DocumentNotice,
	decorators: [
		(Story) => (
			<PartStage name="DocumentNotice">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const InTrash = meta.story({ args: { notice: d.removed } });
export const Tomorrow = meta.story({ args: { notice: { ...d.removed, daysLeft: 1 } } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
