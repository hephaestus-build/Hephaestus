import { expect, fn, userEvent, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import { expectNoPageOverflow } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";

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

/** Reset leaves once nothing is filtered, and focus stays in the toolbar, before the first filter. */
export const Filtered = meta.story({
	args: { hasFilter: true, children: <Button variant="outline">Repository</Button> },
	render: (args) => (
		<Stateful initial={args.hasFilter}>
			{(hasFilter, setHasFilter) => (
				<FilterToolbar
					{...args}
					hasFilter={hasFilter}
					onReset={() => {
						args.onReset();
						setHasFilter(false);
					}}
				/>
			)}
		</Stateful>
	),
	play: async ({ args, canvas }) => {
		const filter = canvas.getByRole("button", { name: "Repository" });
		filter.focus();
		await userEvent.tab();
		await expect(canvas.getByRole("button", { name: "Reset" })).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(args.onReset).toHaveBeenCalledOnce();
		await expect(canvas.queryByRole("button", { name: "Reset" })).not.toBeInTheDocument();
		await waitFor(async () => expect(canvas.getByRole("group", { name: "Filters" })).toHaveFocus());
		await userEvent.tab();
		await expect(filter).toHaveFocus();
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
