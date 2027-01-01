import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { DocumentStats } from "./DocumentStats";

const meta = preview.meta({
	component: DocumentStats,
	args: examples.DocumentStats,
	decorators: [
		(Story) => (
			<PartStage name="DocumentStats">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const Selection = meta.story({ args: { selection: { words: 7, characters: 39 } } });
export const OneWord = meta.story({ args: { selection: { words: 1, characters: 1 } } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
