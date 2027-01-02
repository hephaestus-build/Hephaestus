import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";
import { expectSettledVisible } from "@/stories/overlay";
import { expectNoPageOverflow } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";

import { catalogListItems } from "./catalog-examples";
import { LearningCatalogPage } from "./LearningCatalogPage";

const meta = preview.meta({
	component: LearningCatalogPage,
	tags: ["page"],
	parameters: { layout: "fullscreen" },
	decorators: [withStandardPage],
	args: {
		state: { status: "ready", items: catalogListItems },
		pendingKeys: new Set<string>(),
		orderPending: false,
		search: "",
		onSearchChange: fn(),
		entryLink: ({ key }) => <a href={`?entry=${key}`} />,
		onAdd: fn(async () => true),
		onOrderCompetencies: fn(),
		onSetOffered: fn(),
	},
	render: (args) => (
		<Stateful initial={args.search}>
			{(search, setSearch) => (
				<LearningCatalogPage
					{...args}
					search={search}
					onSearchChange={(typed) => {
						args.onSearchChange(typed);
						setSearch(typed);
					}}
				/>
			)}
		</Stateful>
	),
});

async function openMenu(scope: Pick<typeof screen, "getAllByRole">, name: string) {
	const [trigger] = scope.getAllByRole("button", { name: `More actions for ${name}` });
	if (trigger === undefined) {
		throw new Error(`No menu for ${name}`);
	}
	await userEvent.click(trigger);
	return within(await screen.findByRole("menu"));
}

const openCompetency = async (canvas: Pick<typeof screen, "getByRole">, name: string) =>
	userEvent.click(canvas.getByRole("button", { name: new RegExp(`^${name}`, "u") }));

/**
 * Each competency starts closed and has everything that helps with it, also through another entry.
 * What helps with no competency stands at the end. A new text from Hephaestus waits above the list.
 */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1, name: "Learning catalog" })).toBeVisible();
		await expect(canvas.queryByRole("link", { name: "Pair on risky changes" })).toBeNull();
		await openCompetency(canvas, "Limiting work to one thing");
		await openCompetency(canvas, "Working together");
		await openCompetency(canvas, "Explaining decisions");
		const rows = canvas.getAllByRole("listitem").filter((row) => within(row).queryByRole("button"));
		await expect(rows.map((row) => within(row).getByRole("link").textContent)).toStrictEqual([
			"Make parts that work alone",
			"Keep each commit to one logical change",
			"How to stack changes",
			"Pair on risky changes",
			"Write down one decision",
		]);
		await expect(canvas.getByText("Nothing helps with it yet")).toBeVisible();
		await expect(canvas.getByText("Helps with no competency")).toBeVisible();
		await expect(rows[4]).toHaveTextContent("Excluded");
		await expect(canvas.getByRole("link", { name: "Write down one decision" })).toHaveAttribute(
			"href",
			"?entry=write-down-one-decision",
		);
		await expect(
			canvas.getByText("Hephaestus has a new text for 1 entry that was changed here"),
		).toBeVisible();
	},
});

export const ExcludeAnEntry = meta.story({
	play: async ({ args, canvas }) => {
		await openCompetency(canvas, "Limiting work to one thing");
		const menu = await openMenu(canvas, "Make parts that work alone");
		await userEvent.click(menu.getByRole("menuitem", { name: "Exclude from workspaces" }));
		await expect(args.onSetOffered).toHaveBeenCalledWith(
			expect.objectContaining({ key: "make-parts-that-work-alone" }),
			false,
		);
	},
});

/** The whole order goes to the server, with the one that the admin saw. */
export const ChangeTheOrder = meta.story({
	play: async ({ args, canvas }) => {
		const first = await openMenu(canvas, "Limiting work to one thing");
		await expect(first.getByRole("menuitem", { name: "Move up" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await userEvent.click(first.getByRole("menuitem", { name: "Move down" }));
		await expect(args.onOrderCompetencies).toHaveBeenCalledWith({
			from: ["limiting-work", "working-together", "explaining-decisions"],
			to: ["working-together", "limiting-work", "explaining-decisions"],
		});
	},
});

/** The dialog asks for a type, a name and a key. The text and its links come on the next page. */
export const AddAnEntry = meta.story({
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "New entry" }));
		await userEvent.click(await screen.findByRole("radio", { name: "Guide" }));
		await expectSettledVisible(screen.getByRole("heading", { name: "New guide" }));
		await expect(screen.getByText(/^You write its text on the next page\./u)).toBeVisible();
		await expect(screen.queryByRole("button", { name: /^Helps with/u })).toBeNull();
		await userEvent.type(screen.getByRole("textbox", { name: "Name" }), "How to review");
		await userEvent.click(screen.getByRole("button", { name: "Create guide" }));
		await waitFor(async () =>
			expect(args.onAdd).toHaveBeenCalledWith({
				type: "GUIDE",
				key: "how-to-review",
				name: "How to review",
				helpsWith: [],
			}),
		);
	},
});

/** The search finds a word of the name, the summary, the type or where the text comes from, and lists each entry once. */
export const Search = meta.story({
	play: async ({ canvas }) => {
		await userEvent.type(canvas.getByRole("searchbox", { name: "Search the catalog" }), "practice");
		const found = within(canvas.getByRole("list", { name: "Found in the catalog" }));
		await expect(found.getAllByRole("listitem")).toHaveLength(2);
	},
});

export const NothingFound = meta.story({
	args: { search: "spaceship" },
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Show the whole catalog" }));
		const search = canvas.getByRole("searchbox", { name: "Search the catalog" });
		await expect(search).toHaveValue("");
		await waitFor(async () => expect(search).toHaveFocus());
	},
});

/** A write of one entry is on its way, and so is the order. */
export const Saving = meta.story({
	args: { pendingKeys: new Set(["one-logical-change"]), orderPending: true },
	play: async ({ canvas }) => {
		await openCompetency(canvas, "Limiting work to one thing");
		const menu = await openMenu(canvas, "Keep each commit to one logical change");
		await expect(menu.getByRole("menuitem", { name: "Exclude from workspaces" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

export const Empty = meta.story({
	args: { state: { status: "ready", items: [] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The catalog is empty")).toBeVisible();
		await expect(canvas.queryByRole("searchbox")).toBeNull();
		await expect(canvas.getByRole("button", { name: "New entry" })).toBeEnabled();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("region", { name: "Loading the catalog" })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "New entry" })).toBeDisabled();
	},
});

export const ErrorState = meta.story({
	name: "Error",
	args: {
		state: {
			status: "error",
			error: new Error("The server did not answer"),
			pending: false,
			onRetry: fn(),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load the catalog")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Retry (the catalog)" })).toBeEnabled();
	},
});

/** The catalog of the last read stays on the screen. */
export const RefreshFailed = meta.story({
	args: {
		state: {
			status: "ready",
			items: catalogListItems,
			refreshFailure: {
				error: new Error("The server did not answer"),
				pending: false,
				onRetry: fn(),
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not refresh the catalog")).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Write down one decision" })).toBeVisible();
	},
});

const longName =
	"Explaining the reasons for a decision so that a teammate who joins next quarter can still follow it without asking";

export const LongNames = meta.story({
	args: {
		state: {
			status: "ready",
			items: catalogListItems.map((item) => ({ ...item, name: `${item.name}: ${longName}` })),
		},
	},
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
