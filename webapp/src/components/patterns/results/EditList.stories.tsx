import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";

import { EditList } from "./EditList";

const meta = preview.meta({
	component: EditList,
	parameters: { layout: "padded" },
	args: {
		visibleCount: 2,
		chosenCount: 1,
		onChooseVisible: fn(),
		children: (
			<Button variant="ghost" size="sm">
				Move to group
			</Button>
		),
	},
});

export const SomeChosen = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent("1 chosen");
		await userEvent.click(canvas.getByRole("button", { name: "Choose all" }));
		await expect(args.onChooseVisible).toHaveBeenCalledWith(true);
	},
});

export const AllChosen = meta.story({
	args: { chosenCount: 2 },
	globals: { viewport: { value: "phone390" } },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Choose none" }));
		await expect(args.onChooseVisible).toHaveBeenCalledWith(false);
	},
});

export const NoMatches = meta.story({
	args: {
		visibleCount: 0,
		chosenCount: 0,
		children: (
			<Button variant="ghost" size="sm" disabled>
				Move to group
			</Button>
		),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Choose all" })).toBeDisabled();
	},
});
