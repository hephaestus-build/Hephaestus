import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { ListState } from "./ListState";

const meta = preview.meta({
	component: ListState,
	args: examples.ListState,
	decorators: [
		(Story) => (
			<PartStage name="ListState">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const Offline = meta.story({ args: { state: "offline" } });
export const ErrorState = meta.story({ args: { state: "error" } });
export const Empty = meta.story({ args: { state: "empty" } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
