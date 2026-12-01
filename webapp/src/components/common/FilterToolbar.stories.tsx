import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import { expectNoPageOverflow } from "@/stories/reflow";

import { FilterToolbar } from "./FilterToolbar";

const meta = preview.meta({
	component: FilterToolbar,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		hasFilter: false,
		onReset: fn(),
		children: <span>Filter controls</span>,
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		canvas.getByText("Filter controls");
		await expect(canvas.queryByRole("button", { name: "Reset" })).not.toBeInTheDocument();
	},
});

export const Filtered = meta.story({
	args: { hasFilter: true },
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Reset" }));
		await expect(args.onReset).toHaveBeenCalledOnce();
	},
});

/** A count and two actions are wider than 320px, so they wrap under the filters instead of past them. */
export const ActionsAtReflowWidth = meta.story({
	args: {
		actions: (
			<>
				<p className="text-sm whitespace-nowrap text-muted-foreground">128 results.</p>
				<Button variant="outline">Export results as CSV</Button>
				<Button variant="outline">Export results as JSON</Button>
			</>
		),
	},
	globals: { viewport: { value: "reflow" } },
	play: expectNoPageOverflow,
});
