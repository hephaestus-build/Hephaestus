import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";
import type { ManagedLearningEntry } from "@/api/types.gen";

import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";

import { LearningTabs } from "@/modules/learning/entry/learning-story";
import { entryByKey, managedEntries } from "@/modules/learning/entry/manage-examples";
import { LearningOutcomesManagePage } from "./LearningOutcomesManagePage";

const meta = preview.meta({
	component: LearningOutcomesManagePage,
	tags: ["page"],
	parameters: { layout: "fullscreen" },
	decorators: [
		(Story) => (
			<LearningTabs open="Outcomes">
				<Story />
			</LearningTabs>
		),
		withStandardPage,
	],
	args: {
		state: { status: "ready", entries: managedEntries },
		pendingKeys: new Set<string>(),
		creating: false,
		orderPending: false,
		search: "",
		onSearchChange: fn(),
		entryLink: ({ key }) => <a href={`?entry=${key}`} />,
		releasesLink: <a href="?page=releases" />,
		catalogLink: <a href="?page=catalog" />,
		onCreate: fn(async () => true),
		onOrderCompetencies: fn(),
		onOrderHelpers: fn(),
		onSetHelpsWith: fn(async () => true),
		onSetLook: fn(),
		onSetState: fn(),
		onDelete: fn(),
	},
});

const competencyNames = (canvasElement: HTMLElement) =>
	[...canvasElement.querySelectorAll("h2")].map((heading) => heading.textContent);

async function openActions(
	canvas: { getAllByRole: typeof screen.getAllByRole },
	userEvent: { click: (element: Element) => Promise<void> },
	name: string,
	place = 0,
) {
	const trigger = canvas.getAllByRole("button", { name: `More actions for ${name}` })[place];
	if (trigger === undefined) {
		throw new Error(`No actions button for ${name} at place ${place}`);
	}
	await userEvent.click(trigger);
	return within(await screen.findByRole("menu"));
}

/**
 * Competencies in the order of the workspace, each with what helps with it. An entry that helps with
 * two competencies stands under both. A learning outcome without a competency stands at the end. A
 * row says what members do not see yet, and where its text came from.
 */
export const Default = meta.story({
	play: async ({ canvas, canvasElement }) => {
		await expect(competencyNames(canvasElement)).toEqual([
			expect.stringContaining("Limiting work to one thing"),
			expect.stringContaining("Writing maintainable code"),
			expect.stringContaining("Testing your changes"),
			expect.stringContaining("Working together"),
		]);
		const twice = canvas.getAllByRole("link", { name: "Keep functions small and single-purpose" });
		await expect(twice).toHaveLength(2);
		await expect(twice[0]).toHaveAttribute("href", "?entry=keep-functions-small");
		await expect(
			canvas.getByText("Practice, also helps with Writing maintainable code"),
		).toBeVisible();
		await expect(canvas.getByText("Outcomes without a competency")).toBeVisible();
		await expect(
			canvas
				.getByRole("link", { name: "Keep each commit to one logical change" })
				.closest("[role=listitem]"),
		).toHaveTextContent(/Draft saved .* by Ada Lovelace/u);
		// No row can change its competency by drag, so the spoken help does not offer it.
		await expect(canvas.getByText(/Press Space to pick up a row/u)).not.toHaveTextContent(
			/Left and Right/u,
		);
		await expectNoPageOverflow();
	},
});

/** The order of the competencies is one list. The server gets the order that the admin saw with the new one. */
export const MoveACompetency = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const menu = await openActions(canvas, userEvent, "Limiting work to one thing");
		await expect(menu.getByRole("menuitem", { name: "Move up" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await userEvent.click(menu.getByRole("menuitem", { name: "Move down" }));
		await expect(args.onOrderCompetencies).toHaveBeenCalledWith({
			from: [
				"limiting-work-to-one-thing",
				"writing-maintainable-code",
				"testing-your-changes",
				"working-together",
			],
			to: [
				"writing-maintainable-code",
				"limiting-work-to-one-thing",
				"testing-your-changes",
				"working-together",
			],
		});
	},
});

/** An entry has a place under each competency. A move changes the order under this one only. */
export const MoveAPractice = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const menu = await openActions(canvas, userEvent, "Keep the issue to one concern");
		await userEvent.click(menu.getByRole("menuitem", { name: "Move up" }));
		await expect(args.onOrderHelpers).toHaveBeenCalledWith(
			expect.objectContaining({ key: "limiting-work-to-one-thing" }),
			{
				from: [
					"make-parts-that-work-alone",
					"keep-the-change-reviewable",
					"keep-the-issue-to-one-concern",
					"keep-each-commit-to-one-logical-change",
					"keep-functions-small",
				],
				to: [
					"make-parts-that-work-alone",
					"keep-the-issue-to-one-concern",
					"keep-the-change-reviewable",
					"keep-each-commit-to-one-logical-change",
					"keep-functions-small",
				],
			},
		);
	},
});

/** One button starts either type. The dialog asks which one, and opens with a competency chosen. */
export const StartALearningOutcome = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "New outcome" }));
		const dialog = within(await screen.findByRole("dialog"));
		await expect(dialog.getByRole("radio", { name: "Competency" })).toBeChecked();
		await userEvent.click(dialog.getByRole("radio", { name: "Learning outcome" }));
		await userEvent.type(dialog.getByRole("textbox", { name: "Name" }), "Write a failing test");
		await userEvent.click(dialog.getByRole("button", { name: "Create learning outcome" }));
		await expect(args.onCreate).toHaveBeenCalledWith({
			type: "LEARNING_OUTCOME",
			key: "write-a-failing-test",
			name: "Write a failing test",
			helpsWith: [],
		});
	},
});

/**
 * The search finds an outcome by its name and by what it helps with, each once. The order is not
 * shown while a search is set. Clear brings the list back.
 */
export const Search = meta.story({
	render: (args) => (
		<Stateful initial={args.search}>
			{(search, setSearch) => (
				<LearningOutcomesManagePage {...args} search={search} onSearchChange={setSearch} />
			)}
		</Stateful>
	),
	play: async ({ canvas, canvasElement, userEvent }) => {
		const search = canvas.getByRole("searchbox", { name: "Search outcomes" });
		await userEvent.type(search, "one thing");
		const rows = canvas.getAllByRole("listitem");
		await expect(rows).toHaveLength(2);
		await expect(rows[1]).toHaveTextContent(
			/Split a large change.*Learning outcome that helps with Limiting work to one thing\./u,
		);
		await expect(competencyNames(canvasElement)).toHaveLength(0);
		await expect(canvas.queryByRole("button", { name: /^Reorder/u })).toBeNull();

		await userEvent.click(canvas.getByRole("button", { name: "Clear search" }));
		await expect(competencyNames(canvasElement)).toHaveLength(4);
		await expect(search).toHaveFocus();
	},
});

/** Nothing has these words. One button brings the whole list back. */
export const NothingFound = meta.story({
	args: { search: "deploy" },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByRole("heading", { name: "Nothing found" })).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Show all outcomes" }));
		await expect(args.onSearchChange).toHaveBeenCalledWith("");
	},
});

/** An outcome without a competency has no place to order, so it has no grip and no order in its menu. */
export const NoOrderWithoutACompetency = meta.story({
	play: async ({ canvas, userEvent }) => {
		await expect(
			canvas.queryByRole("button", { name: "Reorder Name the reason in a review comment" }),
		).toBeNull();
		const menu = await openActions(canvas, userEvent, "Name the reason in a review comment");
		await expect(menu.queryByRole("menuitem", { name: "Move up" })).toBeNull();
		await expect(menu.getByRole("menuitem", { name: "Edit" })).toBeVisible();
	},
});

/** One Save is one write: the practice leaves one competency and joins another together. */
export const ChooseWhatItHelpsWith = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const menu = await openActions(canvas, userEvent, "Keep the issue to one concern");
		await userEvent.click(menu.getByRole("menuitem", { name: "Choose what it helps with" }));
		const dialog = within(
			await screen.findByRole("dialog", {
				name: "What “Keep the issue to one concern” helps with",
			}),
		);
		const from = dialog.getByRole("checkbox", { name: "Limiting work to one thing" });
		await expect(from).toBeChecked();
		await userEvent.click(from);
		await userEvent.click(dialog.getByRole("checkbox", { name: "Writing maintainable code" }));
		await userEvent.click(dialog.getByRole("button", { name: "Save" }));
		await expect(args.onSetHelpsWith).toHaveBeenCalledWith(
			expect.objectContaining({ key: "keep-the-issue-to-one-concern" }),
			{ from: ["limiting-work-to-one-thing"], to: ["writing-maintainable-code"] },
		);
		await waitFor(async () => expect(screen.queryByRole("dialog")).toBeNull());
	},
});

/** What members see can be archived, and never deleted. */
export const Archive = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const menu = await openActions(canvas, userEvent, "Keep the change reviewable");
		await expect(menu.queryByRole("menuitem", { name: "Delete" })).toBeNull();
		await userEvent.click(menu.getByRole("menuitem", { name: "Archive" }));
		await expect(args.onSetState).toHaveBeenCalledWith(
			expect.objectContaining({ key: "keep-the-change-reviewable" }),
			"ARCHIVED",
		);
	},
});

/** An archived entry comes back with Restore. A draft that nobody published is deleted after a question. */
export const RestoreAndDelete = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const archived = await openActions(canvas, userEvent, "Test what you change");
		await expect(archived.queryByRole("menuitem", { name: "Archive" })).toBeNull();
		await userEvent.click(archived.getByRole("menuitem", { name: "Restore" }));
		await expect(args.onSetState).toHaveBeenCalledWith(
			expect.objectContaining({ key: "test-what-you-change" }),
			"ACTIVE",
		);
		const draft = await openActions(canvas, userEvent, "Pair on risky changes");
		await expect(draft.queryByRole("menuitem", { name: "Archive" })).toBeNull();
		await expect(draft.queryByRole("menuitem", { name: "Restore" })).toBeNull();
		await userEvent.click(draft.getByRole("menuitem", { name: "Delete" }));
		await expect(args.onDelete).not.toHaveBeenCalled();
		const question = within(await screen.findByRole("alertdialog"));
		await userEvent.click(question.getByRole("button", { name: "Delete practice" }));
		await expect(args.onDelete).toHaveBeenCalledWith(
			expect.objectContaining({ key: "pair-on-risky-changes" }),
		);
	},
});

const offered = (keys: readonly string[]): ManagedLearningEntry[] =>
	managedEntries.map((entry) =>
		keys.includes(entry.key) ? { ...entry, releaseOffered: true } : entry,
	);

/** The catalog speaks once, above the list, with the names of the outcomes. Nothing changes until the admin decides. */
export const NewTextInTheCatalog = meta.story({
	args: {
		state: {
			status: "ready",
			entries: offered(["writing-maintainable-code", "make-parts-that-work-alone"]),
		},
	},
	play: async ({ canvas }) => {
		const news = canvas.getByText(/^The catalog has a new text for/u);
		await expect(news).toHaveTextContent("Writing maintainable code");
		await expect(news).toHaveTextContent("Split a large change into parts that each work alone");
		await expect(canvas.getByRole("link", { name: "Compare" })).toHaveAttribute(
			"href",
			"?page=releases",
		);
	},
});

/** After a large release, the strip names three and counts the others. */
export const NewTextForMany = meta.story({
	args: { state: { status: "ready", entries: offered(managedEntries.map(({ key }) => key)) } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/and 3 more$/u)).toBeVisible();
	},
});

/** A change is on its way for one practice and for the order of the competencies. Their controls wait. */
export const Saving = meta.story({
	args: {
		orderPending: true,
		pendingKeys: new Set(["keep-the-issue-to-one-concern"]),
	},
	play: async ({ canvas, userEvent }) => {
		await expect(
			canvas.getByRole("button", { name: "Reorder Limiting work to one thing" }),
		).toHaveAttribute("aria-disabled", "true");
		const menu = await openActions(canvas, userEvent, "Keep the issue to one concern");
		await expect(menu.getByRole("menuitem", { name: "Choose what it helps with" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

const longName =
	"Explaining the reasons for a decision so that a teammate who joins next quarter can still follow it without asking";

/** Long names wrap in the header of a competency, in a row, and in the strip. */
export const LongNames = meta.story({
	args: {
		state: {
			status: "ready",
			entries: managedEntries.map((entry) => ({
				...entry,
				name: entry.key === "limiting-work-to-one-thing" ? longName : `${entry.name}: ${longName}`,
				releaseOffered: entry.key === "writing-maintainable-code",
				helpedBy: entry.helpedBy.map((ref) => ({ ...ref, name: `${ref.name}: ${longName}` })),
				helpsWith: entry.helpsWith.map((ref) => ({
					...ref,
					name: ref.key === "limiting-work-to-one-thing" ? longName : ref.name,
				})),
			})),
		},
	},
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});

/** A workspace that took nothing from the catalog and wrote nothing yet. */
export const Empty = meta.story({
	args: { state: { status: "ready", entries: [] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "No outcomes here yet" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Take from the catalog" })).toHaveAttribute(
			"href",
			"?page=catalog",
		);
	},
});

/** Only competencies, and nothing that helps. Each says so. */
export const NothingHelpsYet = meta.story({
	args: {
		state: {
			status: "ready",
			entries: [
				{ ...entryByKey("limiting-work-to-one-thing"), helpedBy: [] },
				{ ...entryByKey("writing-maintainable-code"), helpedBy: [] },
			],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText("Nothing helps with it yet")).toHaveLength(2);
		await expect(canvas.queryByText("Outcomes without a competency")).toBeNull();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("region", { name: "Loading outcomes" })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "New outcome" })).toBeDisabled();
	},
});

/** The read failed. The page says so in place of the list and offers to read again. */
export const LoadError = meta.story({
	args: { state: { status: "error", error: { status: 500 }, pending: false, onRetry: fn() } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("We could not load the outcomes");
	},
});

const onRefresh = fn();

/** A later read failed. The page keeps the last list that it read, and says that it can be old. */
export const RefreshFailed = meta.story({
	args: {
		state: {
			status: "ready",
			entries: managedEntries,
			refreshFailure: { error: { status: 500 }, pending: false, onRetry: onRefresh },
		},
	},
	play: async ({ canvas, userEvent }) => {
		const alert = canvas.getByText("We could not refresh this list").closest("[data-slot=alert]");
		await expect(alert).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Keep the change reviewable" })).toBeVisible();

		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(onRefresh).toHaveBeenCalledOnce();
	},
});

/** The server refuses a reader who is no admin of this workspace. Retry would not change that. */
export const NoPermission = meta.story({
	args: { state: { status: "error", error: { status: 403 }, pending: false, onRetry: fn() } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Retry" })).toBeNull();
	},
});
