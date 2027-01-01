import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { renderDialog } from "@/stories/DialogExample";

import type { AvailableCollection, IncludedCollection } from "@/api/types.gen";
import { expectSettledVisible } from "@/stories/overlay";
import { themeColor } from "@/stories/theme-color";

import { OUTLINE_COLLECTION_READERS } from "@/integrations/outline/connections/collection-entries";
import { type Deferred, deferred } from "@/test/async";
import { AddCollectionDialog } from "./AddCollectionDialog";

const meta = preview.meta({
	component: AddCollectionDialog,
	render: renderDialog(AddCollectionDialog),
	parameters: {
		layout: "centered",
		docs: isolatedDocs,
	},
	args: {
		candidates: { status: "loading" },
		open: true,
		onOpenChange: fn(),
		onInclude: fn(async () => []),
	},
});

const candidates: AvailableCollection[] = [
	{ nativeId: "col-product", name: "Product" },
	{ nativeId: "col-design", name: "Design System" },
	{ nativeId: "col-research", name: "Research Notes" },
];

/** The candidates as the route hands them over once Outline has answered. */
const read = (items: readonly AvailableCollection[]) => ({
	status: "ready" as const,
	items,
});

export const Loading = meta.story();

export const ProbeFailed = meta.story({
	args: {
		candidates: {
			status: "error",
			pending: false,
			error: {
				type: "about:blank",
				title: "Bad Gateway",
				status: 502,
				detail: "Outline did not respond to collections.list.",
			},
			onRetry: fn(),
		},
	},
	play: async () => {
		const dialog = await screen.findByRole("dialog");
		await expectSettledVisible(await within(dialog).findByText(/outline did not respond/iu));
		within(dialog).getByRole("button", { name: /^retry$/iu });
	},
});

export const NoCollectionsToAdd = meta.story({
	args: { candidates: read([]) },
	play: async () => {
		const dialog = await screen.findByRole("dialog");
		await expectSettledVisible(await within(dialog).findByText("No collections to add"));
		within(dialog).getByText(/add the owner of the API key/iu);
	},
});

export const PopulatedSearchable = meta.story({
	args: { candidates: read(candidates) },
	play: async () => {
		const dialog = await screen.findByRole("dialog");

		await within(dialog).findByRole("option", { name: /product/iu });
		await expect(dialog).toHaveAccessibleDescription(
			expect.stringContaining(OUTLINE_COLLECTION_READERS),
		);

		await userEvent.type(
			within(dialog).getByRole("searchbox", { name: "Search Outline collections" }),
			"design",
		);
		within(dialog).getByText("Design System");
		await expect(within(dialog).queryByText("Research Notes")).not.toBeInTheDocument();

		const design = within(dialog).getByRole("option", { name: /design system/iu });
		const check = design.querySelector<HTMLElement>(":scope > span[aria-hidden=true]");
		if (check === null) {
			throw new Error("Expected the collection option's check indicator.");
		}
		await expect(design).toHaveAttribute("aria-selected", "false");
		await expect(getComputedStyle(check).borderTopColor).toBe(
			themeColor(check, "control-edge", "border-top-color"),
		);
		await userEvent.click(design);
		await expect(within(dialog).getByRole("button", { name: /add 1 collection/iu })).toBeEnabled();
	},
});

export const MultiSelect = meta.story({
	args: { candidates: read(candidates) },
	play: async () => {
		const dialog = await screen.findByRole("dialog");
		await expect(await within(dialog).findByRole("listbox")).toHaveAttribute(
			"aria-multiselectable",
			"true",
		);

		await userEvent.click(await within(dialog).findByRole("option", { name: /product/iu }));
		await userEvent.click(within(dialog).getByRole("option", { name: /design system/iu }));

		await expect(within(dialog).getByRole("option", { name: /product/iu })).toHaveAttribute(
			"aria-selected",
			"true",
		);
		await expect(within(dialog).getByRole("button", { name: /add 2 collections/iu })).toBeEnabled();

		await userEvent.type(
			within(dialog).getByRole("searchbox", { name: "Search Outline collections" }),
			"réséarch",
		);
		await expect(within(dialog).getByRole("searchbox")).toHaveAccessibleDescription(
			"1 collection · 2 selected outside this search",
		);
		await expect(within(dialog).getByRole("button", { name: /add 2 collections/iu })).toBeEnabled();

		await userEvent.clear(
			within(dialog).getByRole("searchbox", { name: "Search Outline collections" }),
		);
		await userEvent.click(await within(dialog).findByRole("option", { name: /product/iu }));
		await expect(within(dialog).getByRole("button", { name: /add 1 collection/iu })).toBeEnabled();
	},
});

export const KeyboardNavigation = meta.story({
	args: { candidates: read(candidates) },
	play: async ({ args }) => {
		const dialog = await screen.findByRole("dialog");
		const search = await within(dialog).findByRole("searchbox", {
			name: "Search Outline collections",
		});
		await waitFor(async () => expect(search).toHaveFocus());

		// The list is one tab stop of its own, after the search field. Its options take real focus.
		const product = within(dialog).getByRole("option", { name: /product/iu });
		within(dialog).getByRole("listbox", { name: "Outline collections" });
		await userEvent.tab();
		await waitFor(async () => expect(product).toHaveFocus());

		// Space toggles an option of a list that takes several, and includes nothing yet.
		await userEvent.keyboard(" ");
		await waitFor(async () => expect(product).toHaveAttribute("aria-selected", "true"));
		await expect(args.onInclude).not.toHaveBeenCalled();

		await userEvent.keyboard(" ");
		await waitFor(async () => expect(product).toHaveAttribute("aria-selected", "false"));
		await expect(
			within(dialog).getByRole("button", { name: /^add collections$/iu }),
		).toBeDisabled();
	},
});

export const EmptySearchResult = meta.story({
	args: { candidates: read(candidates) },
	play: async () => {
		const dialog = await screen.findByRole("dialog");
		await userEvent.type(
			await within(dialog).findByRole("searchbox", { name: "Search Outline collections" }),
			"nothing-matches-this",
		);
		await waitFor(() => expect(within(dialog).getByText(/no matching collections/iu)));
		await expect(within(dialog).queryByRole("listbox")).not.toBeInTheDocument();
	},
});

/** Escape empties the search and keeps the dialog open. The next Escape closes the dialog. */
export const EscapeClearsSearchFirst = meta.story({
	args: { candidates: read(candidates) },
	play: async ({ args }) => {
		const dialog = await screen.findByRole("dialog");
		const search = await within(dialog).findByRole("searchbox", {
			name: "Search Outline collections",
		});
		await waitFor(async () => expect(search).toHaveFocus());
		await userEvent.keyboard("design{Escape}");
		await expect(search).toHaveValue("");
		await expect(search).toHaveFocus();
		await expect(within(dialog).getByRole("option", { name: /research notes/iu })).toBeVisible();
		await expect(args.onOpenChange).not.toHaveBeenCalled();

		await userEvent.keyboard("{Escape}");
		await waitFor(async () => expect(args.onOpenChange).toHaveBeenCalledOnce());
	},
});

/**
 * The route's answer to the request. The play settles it only after it has seen the request in
 * flight, so the check never races a timer.
 */
let answer: Deferred<readonly IncludedCollection[]> | undefined;

export const Including = meta.story({
	args: {
		candidates: read(candidates),
		onInclude: fn(async () => {
			answer = deferred();
			return answer.promise;
		}),
	},
	play: async ({ args }) => {
		const dialog = await screen.findByRole("dialog");
		await userEvent.click(await within(dialog).findByRole("option", { name: /product/iu }));
		await userEvent.click(within(dialog).getByRole("option", { name: /design system/iu }));
		await userEvent.type(
			within(dialog).getByRole("searchbox", { name: "Search Outline collections" }),
			"{Enter}",
		);

		await expectSettledVisible(await within(dialog).findByRole("button", { name: "Adding…" }));
		await expect(args.onInclude).toHaveBeenCalledOnce();
		await expect(args.onInclude).toHaveBeenCalledWith(["col-product", "col-design"]);
		await expect(within(dialog).getByRole("button", { name: "Cancel" })).toBeDisabled();
	},
});

/** A collection that the server refuses stays selected under its reason. */
export const Refused = meta.story({
	args: {
		candidates: read(candidates),
		onInclude: fn(async () => [
			{ nativeId: "col-product", refusal: "The API key can no longer read this collection." },
		]),
	},
	play: async () => {
		const dialog = await screen.findByRole("dialog");
		const product = await within(dialog).findByRole("option", { name: /product/iu });
		await userEvent.click(product);
		await userEvent.click(within(dialog).getByRole("button", { name: "Add 1 collection" }));

		await expectSettledVisible(
			await within(dialog).findByText("Product: The API key can no longer read this collection."),
		);
		await expect(product).toHaveAttribute("aria-selected", "true");
		await expect(within(dialog).getByRole("button", { name: "Add 1 collection" })).toBeEnabled();
	},
});
