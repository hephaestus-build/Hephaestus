import { expect, fn, screen } from "storybook/test";
import preview from "#.storybook/preview";
import { merge, pull } from "@/stories/integrations/examples";
import { ActivitySourcePicker } from "./ActivitySourcePicker";

const meta = preview.meta({
	component: ActivitySourcePicker,
	args: { choices: [pull.origin, merge.origin], selected: pull.origin, onChange: fn() },
});

export const SwitchSource = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Activity source" }));
		await userEvent.click(await screen.findByRole("option", { name: /GitLab/u }));
		await expect(args.onChange).toHaveBeenCalledWith(merge.origin.sourceKey);
	},
});
export const OneSource = meta.story({ args: { choices: [pull.origin] } });
export const Empty = meta.story({ args: { choices: [], selected: undefined } });
