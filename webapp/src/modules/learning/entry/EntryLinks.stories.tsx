import { useState } from "react";
import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";

import { EntryLinks, type EntryLinksProps } from "./EntryLinks";
import { entryByKey } from "./manage-examples";

const outcome = entryByKey("make-parts-that-work-alone");

const meta = preview.meta({
	component: EntryLinks,
	parameters: { layout: "padded" },
	args: {
		entry: outcome,
		side: "helpedBy",
		busy: false,
		entryLink: ({ key }) => <a href={`?entry=${key}`} />,
		onChoose: fn(),
		onOrder: fn(async () => true),
	},
});

/** What helps with a learning outcome, in the order that members see. An archived entry says so. */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const rows = canvas.getAllByRole("listitem");
		await expect(rows).toHaveLength(5);
		await expect(rows[0]).toHaveTextContent(/Split your next change.*Activity/u);
		await expect(rows[4]).toHaveTextContent(/The week that one large change cost.*Archived.*Case/u);
		await expect(canvas.getByRole("link", { name: "Split your next change" })).toHaveAttribute(
			"href",
			"?entry=split-your-next-change",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Change what helps" }));
		await expect(args.onChoose).toHaveBeenCalledOnce();
	},
});

function OrderedLinks(args: EntryLinksProps) {
	const [entry, setEntry] = useState(args.entry);
	return (
		<EntryLinks
			{...args}
			entry={entry}
			onOrder={async (change) => {
				const saved = await args.onOrder?.(change);
				if (saved !== true) {
					return false;
				}
				setEntry({
					...entry,
					helpedBy: change.to.flatMap((key) => entry.helpedBy.filter((ref) => ref.key === key)),
				});
				return true;
			}}
		/>
	);
}

/**
 * The buttons change the order, one place for each press. The button keeps the focus while its row
 * moves, so a second press moves the same row again. A screen reader hears the new position.
 */
export const ChangeTheOrder = meta.story({
	render: (args) => <OrderedLinks {...args} />,
	play: async ({ args, canvas, userEvent }) => {
		const down = () => canvas.getByRole("button", { name: "Move Split your next change down" });
		await expect(
			canvas.getByRole("button", { name: "Move Split your next change up" }),
		).toHaveAttribute("aria-disabled", "true");
		down().focus();
		await userEvent.keyboard("{Enter}");
		await expect(args.onOrder).toHaveBeenLastCalledWith({
			from: outcome.helpedBy.map(({ key }) => key),
			to: [
				"keep-the-change-reviewable",
				"split-your-next-change",
				"stacked-changes",
				"a-split-migration",
				"the-lost-week",
			],
		});
		await expect(down()).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(canvas.getAllByRole("listitem")[2]).toHaveTextContent("Split your next change");
		await expect(canvas.getByRole("status")).toHaveTextContent(
			"Moved Split your next change to position 3 of 5.",
		);
	},
});

/** The server refused the move, and the host said why. The order stays, and nothing says that it moved. */
export const MoveRefused = meta.story({
	args: { onOrder: fn(async () => false) },
	render: (args) => <OrderedLinks {...args} />,
	play: async ({ args, canvas, userEvent }) => {
		const down = canvas.getByRole("button", { name: "Move Split your next change down" });
		await userEvent.click(down);
		await expect(args.onOrder).toHaveBeenCalledOnce();
		await expect(canvas.getAllByRole("listitem")[0]).toHaveTextContent("Split your next change");
		await expect(canvas.getByRole("status")).toBeEmptyDOMElement();
		await expect(down).toHaveFocus();
	},
});

/** What an entry helps with has no order. */
export const HelpsWith = meta.story({
	args: { entry: entryByKey("keep-functions-small"), side: "helpsWith" },
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("listitem")).toHaveLength(2);
		await expect(canvas.queryByRole("button", { name: /^Move/u })).toBeNull();
	},
});

/** The list is chosen elsewhere and has no order to change, so it only leads to each entry. */
export const OnlyToRead = meta.story({
	args: { onChoose: undefined, onOrder: undefined, note: "You choose it there." },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/You choose it there\.$/u)).toBeVisible();
		await expect(canvas.queryByRole("button")).toBeNull();
		await expect(canvas.getAllByRole("listitem")).toHaveLength(5);
	},
});

/** No link yet: the section says what that means for members. */
export const Empty = meta.story({
	args: { entry: entryByKey("ask-early"), side: "helpsWith" },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("It helps with nothing yet, so members find it only in its list."),
		).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Choose what it helps with" })).toBeVisible();
	},
});

/** A write is on its way, so no second one starts. */
export const Busy = meta.story({
	args: { busy: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Change what helps" })).toBeDisabled();
		await expect(
			canvas.getByRole("button", { name: "Move Split your next change down" }),
		).toHaveAttribute("aria-disabled", "true");
	},
});

const longName =
	"Explaining the reasons for a decision so that a teammate who joins next quarter can still follow it without asking";

export const LongNames = meta.story({
	args: {
		entry: {
			...outcome,
			helpedBy: outcome.helpedBy.map((ref) => ({ ...ref, name: `${ref.name}: ${longName}` })),
		},
	},
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
