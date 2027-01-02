import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { Button } from "./Button";

const meta = preview.meta({
	component: Button,
	args: examples.Button,
	decorators: [
		(Story) => (
			<PartStage name="Button">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const Neutral = meta.story({ args: { tone: "neutral", label: "Cancel" } });
export const Danger = meta.story({ args: { tone: "danger", label: "Delete" } });
export const Disclosure = meta.story({ args: { disclosure: true } });
export const Disabled = meta.story({ args: { disabled: true, onPress: fn() } });
export const Pending = meta.story({ args: { pending: true, label: "Publishing…", onPress: fn() } });

export const LocalAction = meta.story({
	args: { label: "Show details", onPress: fn() },
	play: async ({ canvas, userEvent, args }) => {
		const action = canvas.getByRole("button", { name: "Show details" });
		action.focus();
		await userEvent.keyboard("{Enter}");
		await expect(args.onPress).toHaveBeenCalledOnce();
	},
});
export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
