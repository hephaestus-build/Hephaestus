import { expect, fn, screen } from "storybook/test";
import preview from "#.storybook/preview";
import { merge, pull } from "@/stories/integrations/examples";
import { activitySources } from "./activity-source";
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

const groups = activitySources(
	["lab/robotics", "lab/graphics"].map((title, index) => ({
		...merge,
		kind: "tool",
		title,
		origin: { ...merge.origin, sourceKey: String(17 + index) },
	})),
);

export const TwoGroupsOnOneServer = meta.story({
	args: { choices: groups, selected: groups[0] },
	play: async ({ canvas, userEvent, args }) => {
		const trigger = canvas.getByRole("combobox", { name: "Activity source" });
		await expect(trigger).toHaveTextContent("GitLab · lab/robotics");
		await userEvent.click(trigger);
		await userEvent.click(await screen.findByRole("option", { name: /lab\/graphics/u }));
		await expect(args.onChange).toHaveBeenCalledWith("18");
	},
});
