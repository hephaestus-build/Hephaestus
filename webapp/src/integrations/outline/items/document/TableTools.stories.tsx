import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { TableTools } from "./TableTools";

const meta = preview.meta({
	component: TableTools,
	args: examples.TableTools,
	decorators: [
		(Story) => (
			<PartStage name="TableTools">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const Column = meta.story({ args: { selection: "column" } });
export const Range = meta.story({ args: { selection: "cells" } });
export const Merged = meta.story({ args: { selection: "merged" } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
