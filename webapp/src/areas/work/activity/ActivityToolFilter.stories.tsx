import { expect, fn, screen } from "storybook/test";
import preview from "#.storybook/preview";
import type { ProviderOrigin } from "@/api/types.gen";
import { merge, pull } from "@/stories/integrations/examples";
import { Stateful } from "@/stories/stateful";
import { activitySources } from "./activity-source";
import { ActivityToolFilter } from "./ActivityToolFilter";

const meta = preview.meta({
	component: ActivityToolFilter,
	args: { choices: [pull.origin, merge.origin], selected: pull.origin, onChange: fn() },
});

export const SwitchTool = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Tool" }));
		await expect(await screen.findByRole("option", { name: "All tools" })).toBeVisible();
		await userEvent.click(await screen.findByRole("option", { name: /GitLab/u }));
		await expect(args.onChange).toHaveBeenCalledWith(merge.origin.sourceKey);
	},
});
export const OneSource = meta.story({
	args: { choices: [pull.origin] },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("combobox")).toBeNull();
	},
});
export const Empty = meta.story({ args: { choices: [], selected: undefined } });

export const AllTools = meta.story({
	args: { selected: undefined },
	render: (args) => (
		<Stateful<ProviderOrigin | undefined> initial={args.selected}>
			{(selected, setSelected) => (
				<ActivityToolFilter
					{...args}
					selected={selected}
					onChange={(key) => {
						args.onChange(key);
						setSelected(args.choices.find((choice) => choice.sourceKey === key));
					}}
				/>
			)}
		</Stateful>
	),
	play: async ({ canvas, userEvent, args }) => {
		const trigger = canvas.getByRole("combobox", { name: "Tool" });
		await expect(trigger).toHaveTextContent("All tools");
		await userEvent.click(trigger);
		await userEvent.click(await screen.findByRole("option", { name: /GitLab/u }));
		await expect(args.onChange).toHaveBeenCalledWith(merge.origin.sourceKey);
		await expect(trigger).toHaveTextContent("GitLab");
		await userEvent.click(trigger);
		await userEvent.click(await screen.findByRole("option", { name: "All tools" }));
		await expect(args.onChange).toHaveBeenLastCalledWith(undefined);
		await expect(trigger).toHaveTextContent("All tools");
	},
});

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
		const trigger = canvas.getByRole("combobox", { name: "Tool" });
		await expect(trigger).toHaveTextContent("GitLab · lab/robotics");
		await userEvent.click(trigger);
		await userEvent.click(await screen.findByRole("option", { name: /lab\/graphics/u }));
		await expect(args.onChange).toHaveBeenCalledWith("18");
	},
});
