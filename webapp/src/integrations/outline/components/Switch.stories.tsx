import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { Stateful } from "@/stories/stateful";
import { Switch } from "./Switch";

const meta = preview.meta({
	component: Switch,
	args: examples.Switch,
	decorators: [
		(Story) => (
			<PartStage name="Switch">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const Off = meta.story({ args: { checked: false } });

export const Keyboard = meta.story({
	args: { onChange: fn() },
	render: (args) => (
		<Stateful initial={args.checked}>
			{(value, set) => (
				<Switch
					{...args}
					checked={value}
					onChange={(next) => {
						set(next);
						args.onChange?.(next);
					}}
				/>
			)}
		</Stateful>
	),
	play: async ({ canvas, userEvent, args }) => {
		const control = canvas.getByRole("switch", { name: "Highlight changes" });
		control.focus();
		await userEvent.keyboard(" ");
		await expect(control).not.toBeChecked();
		await expect(args.onChange).toHaveBeenLastCalledWith(false);
		await userEvent.keyboard(" ");
		await expect(control).toBeChecked();
		await expect(args.onChange).toHaveBeenLastCalledWith(true);
	},
});
export const Disabled = meta.story({ args: { disabled: true, onChange: fn() } });
export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
