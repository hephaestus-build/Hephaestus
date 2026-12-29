import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { renderDialog } from "@/stories/DialogExample";

import type { OutlineCollectionCandidate } from "@/api/types.gen";
import { expectSettledVisible } from "@/stories/overlay";
import { themeColor } from "@/stories/theme-color";

import { type Deferred, deferred } from "@/test/async";
import { AddCollectionDialog } from "./AddCollectionDialog";
import { OUTLINE_COLLECTION_READERS } from "./outline-collection-readers";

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
		onRegister: fn(),
	},
});

const candidates: OutlineCollectionCandidate[] = [
	{
		collectionId: "col-engineering",
		name: "Engineering",
		urlId: "engineering-4nZ3x",
		color: "#4E5C6E",
		alreadyMirrored: true,
	},
	{
		collectionId: "col-product",
		name: "Product",
		urlId: "product-2mR8v",
		icon: "🧭",
		alreadyMirrored: false,
	},
	{
		collectionId: "col-design",
		name: "Design System",
		urlId: "design-5tK7q",
		alreadyMirrored: false,
	},
	{
		collectionId: "col-research",
		name: "Research Notes",
		urlId: "research-8pL4m",
		alreadyMirrored: false,
	},
];

/** The candidates as the route hands them over once Outline has answered. */
const read = (items: readonly OutlineCollectionCandidate[]) => ({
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

export const NoVisibleCollections = meta.story({
	args: { candidates: read([]) },
	play: async () => {
		const dialog = await screen.findByRole("dialog");
		await expectSettledVisible(
			await within(dialog).findByText(/this token cannot see any collections/iu),
		);
		within(dialog).getByText(/add the bot user/iu);
	},
});

export const PopulatedSearchable = meta.story({
	args: { candidates: read(candidates) },
	play: async () => {
		const dialog = await screen.findByRole("dialog");

		const mirrored = await within(dialog).findByRole("option", { name: /engineering/iu });
		await expect(dialog).toHaveAccessibleDescription(
			expect.stringContaining(OUTLINE_COLLECTION_READERS),
		);
		await expect(mirrored).toHaveAttribute("data-disabled");
		within(dialog).getByText(/already mirrored/iu);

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

		// The list is one tab stop of its own, after the search field; its options take real focus,
		// starting past a collection that is already mirrored.
		const engineering = within(dialog).getByRole("option", { name: /engineering/iu });
		const product = within(dialog).getByRole("option", { name: /product/iu });
		within(dialog).getByRole("listbox", { name: "Outline collections" });
		await userEvent.tab();
		await waitFor(async () => expect(product).toHaveFocus());
		await expect(engineering).toHaveAttribute("aria-disabled", "true");

		// Space toggles an option of a list that takes several, and registers nothing yet.
		await userEvent.keyboard(" ");
		await waitFor(async () => expect(product).toHaveAttribute("aria-selected", "true"));
		await expect(args.onRegister).not.toHaveBeenCalled();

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
		await waitFor(() => expect(within(dialog).getByText(/no collections match your search/iu)));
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

export const AllAlreadyMirrored = meta.story({
	args: { candidates: read(candidates.map((c) => ({ ...c, alreadyMirrored: true }))) },
	play: async () => {
		const dialog = await screen.findByRole("dialog");
		await expectSettledVisible(
			await within(dialog).findByText(/every visible collection is already mirrored/iu),
		);
		await expect(within(dialog).queryByRole("listbox")).not.toBeInTheDocument();
	},
});

/**
 * The route's answers to the registrations, in order. The play settles each one only after it has
 * seen that registration in flight, so the check never races a timer.
 */
let registrationAnswers: Deferred<void>[] = [];
const awaitRegistrationAnswers = () => {
	registrationAnswers = [];
};

export const RegisteringSequentially = meta.story({
	args: {
		candidates: read(candidates),
		onRegister: fn(async () => {
			const registered = deferred();
			registrationAnswers.push(registered);
			await registered.promise;
		}),
	},
	beforeEach: awaitRegistrationAnswers,
	play: async ({ args }) => {
		const dialog = await screen.findByRole("dialog");
		await userEvent.click(await within(dialog).findByRole("option", { name: /product/iu }));
		await userEvent.click(within(dialog).getByRole("option", { name: /design system/iu }));
		await userEvent.type(
			within(dialog).getByRole("searchbox", { name: "Search Outline collections" }),
			"{Enter}",
		);

		await expectSettledVisible(await within(dialog).findByText(/adding 1 of 2…/iu));
		await expect(args.onRegister).toHaveBeenCalledOnce();
		registrationAnswers.shift()?.resolve();
		await expectSettledVisible(await within(dialog).findByText(/adding 2 of 2…/iu));
		await expect(args.onRegister).toHaveBeenCalledTimes(2);
		registrationAnswers.shift()?.resolve();
	},
});
