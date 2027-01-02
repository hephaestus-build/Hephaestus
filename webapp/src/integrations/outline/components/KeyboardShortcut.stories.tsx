import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { KeyboardShortcut } from "./KeyboardShortcut";

const meta = preview.meta({
	component: KeyboardShortcut,
	args: examples.KeyboardShortcut,
	decorators: [
		(Story) => (
			<PartStage name="KeyboardShortcut">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const WithShift = meta.story({ args: { keys: "⌃ ⇧ 2" } });
export const ReturnKey = meta.story({ args: { keys: "↵" } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
