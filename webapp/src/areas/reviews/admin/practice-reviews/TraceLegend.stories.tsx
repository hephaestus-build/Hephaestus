import { useState } from "react";
import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import { expectSettledVisible } from "@/stories/overlay";

import { TraceLegend, type TraceLegendProps } from "./TraceLegend";

/**
 * The trace's legend: a "Legend" button in the trace's toolbar, and over the trace a sample of each
 * mark the rail draws, drawn by the same part, beside a short name and one line, grouped by what it
 * marks. It opens over the rail, so the rail does not move.
 */
function LegendInToolbar(props: TraceLegendProps) {
	const [open, setOpen] = useState(props.open);
	return (
		<TraceLegend
			{...props}
			open={open}
			onOpenChange={(next) => {
				setOpen(next);
				props.onOpenChange(next);
			}}
		/>
	);
}

const meta = preview.meta({
	parameters: { docs: isolatedDocs },
	component: TraceLegend,
	decorators: [
		(Story) => (
			<div className="flex w-[40rem] max-w-full justify-end p-4">
				<Story />
			</div>
		),
	],
	args: {
		open: false,
		onOpenChange: fn(),
	},
	render: (args) => <LegendInToolbar {...args} />,
});

/** Closed: only the button, in the toolbar where the reader finds it. */
export const Closed = meta.story({
	play: async ({ canvas, args, userEvent }) => {
		const button = canvas.getByRole("button", { name: "Legend" });
		await expect(button).toHaveAttribute("aria-expanded", "false");
		await expect(screen.queryByRole("dialog", { name: "Legend" })).toBeNull();
		await userEvent.click(button);
		await expect(args.onOpenChange).toHaveBeenCalledWith(true);
		// The popover fades in, so it is asserted once it has settled.
		await expectSettledVisible(await screen.findByRole("dialog", { name: "Legend" }));
	},
});

/** Opened by the button, it opens at its top: focus lands on the title, not on a term far down. */
export const FocusesItsTitleWhenOpened = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Legend" }));
		const dialog = within(await screen.findByRole("dialog", { name: "Legend" }));
		// UI SDK moves the initial focus after the popup mounts, not in the same frame.
		await waitFor(async () => {
			await expect(dialog.getByRole("heading", { name: "How to read the trace" })).toHaveFocus();
		});
	},
});

export const Open = meta.story({
	args: { open: true },
	play: async () => {
		const region = await screen.findByRole("dialog", { name: "Legend" });
		const legend = within(region);
		// It opens at its top, so the first group is in view and no term's tooltip shows.
		await expectSettledVisible(legend.getByRole("heading", { name: "How to read the trace" }));
		for (const group of [
			"Stages",
			"Steps",
			"Where a path ends",
			"Observations and feedback",
			"Connections",
			"Rail",
			"Icons",
		]) {
			await expect(legend.getByRole("region", { name: group })).toBeVisible();
		}
		// Every mark a stage's header can carry, not only two of them.
		for (const mark of ["Stopped here", "Lost here", "Time went here", "Waiting here"]) {
			await expect(legend.getByText(mark)).toBeVisible();
		}
		await expect(legend.getByText("You started here")).toBeVisible();
		const rail = within(legend.getByRole("region", { name: "Rail" }));
		await expect(rail.getByText("Dashed")).toBeVisible();
		await expect(rail.getByText("Grey words")).toBeVisible();
		await expect(rail.queryByText(/^Merged/u)).toBeNull();
		for (const end of ["Delivered", "Did not arrive", "Open", "No feedback listed"]) {
			await expect(
				within(legend.getByRole("region", { name: "Where a path ends" })).getByText(end),
			).toBeVisible();
		}
		// Where a piece went, in the tags its row carries.
		await expect(legend.getByText("On the work")).toBeVisible();
		await expect(legend.queryByText("On GitHub")).toBeNull();
		await expect(legend.queryByText("In conversation")).toBeNull();
		// A closed glossary tooltip for the same word stays in the page as `hidden`.
		await expect(legend.getByText("Withheld", { ignore: "[hidden], [hidden] *" })).toBeVisible();
		// What an admin may know of an answer: that it was given, never how the developer rated it.
		await expect(legend.queryByText("Helpful")).toBeNull();
		await expect(legend.queryByText(/verdict/iu)).toBeNull();
		const cannot = legend.getByRole("heading", { name: "What the trace cannot show" });
		await expect(cannot.nextElementSibling?.querySelectorAll("li")).toHaveLength(3);
	},
});

/** The phone: one column, inside the screen, scrolling on its own. */
export const OpenOnAPhone = meta.story({
	args: { open: true },
	globals: { viewport: { value: "phone390" } },
	play: async () => {
		const region = await screen.findByRole("dialog", { name: "Legend" });
		await expectSettledVisible(region);
		await expect(region.getBoundingClientRect().right).toBeLessThanOrEqual(window.innerWidth);
	},
});
