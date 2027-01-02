import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";
import { precedes } from "@/test/dom";

import type { ManagedEntry } from "./learning-api";
import { entryByKey, managedEntries } from "./learning-fixtures";
import { LearningManagePage } from "./LearningManagePage";

const idle = { competencyOrder: false, keys: new Set<string>() };

const meta = preview.meta({
	component: LearningManagePage,
	parameters: { layout: "fullscreen" },
	decorators: [withStandardPage],
	args: {
		state: { status: "ready", entries: managedEntries },
		pending: idle,
		nameFilter: "",
		onNameFilterChange: fn(),
		missingCompetencies: new Map(),
		entryLink: (entry) => <a href={`?entry=${entry.key}`} />,
		releasesLink: <a href="?page=releases" />,
		catalogLink: <a href="?page=catalog" />,
		onCreate: fn(),
		onOrderCompetencies: fn(),
		onOrderMaterial: fn(),
		onSetCompetencies: fn(async () => true),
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
 * Competencies in the order of the workspace. A practice stands under each of its competencies, and
 * under Other when it has none. A row says what members do not see yet, and where its text came from.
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
		await expect(canvas.getByText("Also under Writing maintainable code")).toBeVisible();
		await expect(canvas.getByText("Also under Limiting work to one thing")).toBeVisible();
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

/** A practice has a place under each competency. A move changes the order under this one only. */
export const MoveAPractice = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const menu = await openActions(canvas, userEvent, "Keep the issue to one concern");
		await userEvent.click(menu.getByRole("menuitem", { name: "Move up" }));
		await expect(args.onOrderMaterial).toHaveBeenCalledWith(
			expect.objectContaining({ key: "limiting-work-to-one-thing" }),
			{
				from: [
					"keep-the-change-reviewable",
					"keep-the-issue-to-one-concern",
					"keep-each-commit-to-one-logical-change",
					"keep-functions-small",
				],
				to: [
					"keep-the-issue-to-one-concern",
					"keep-the-change-reviewable",
					"keep-each-commit-to-one-logical-change",
					"keep-functions-small",
				],
			},
		);
	},
});

function FilteringPage(args: Parameters<typeof LearningManagePage>[0]) {
	return (
		<Stateful initial={args.nameFilter}>
			{(nameFilter, setNameFilter) => (
				<LearningManagePage
					{...args}
					nameFilter={nameFilter}
					onNameFilterChange={(next) => {
						args.onNameFilterChange(next);
						setNameFilter(next);
					}}
				/>
			)}
		</Stateful>
	);
}

/**
 * The filter shows each competency and practice with the typed letters in its name, once, with its
 * place. The order is not shown while the filter is set. Clear brings the list back.
 */
export const FilterByName = meta.story({
	render: (args) => <FilteringPage {...args} />,
	play: async ({ canvas, canvasElement, userEvent }) => {
		const filter = canvas.getByRole("searchbox", { name: "Filter by name" });
		await userEvent.type(filter, " KEEP ");
		await expect(canvas.getByRole("status")).toHaveTextContent("4 found.");
		const rows = canvas.getAllByRole("listitem");
		await expect(rows).toHaveLength(4);
		await expect(rows[0]).toHaveTextContent(
			/Keep each commit to one logical change.*Practice under Limiting work to one thing\..*Draft saved .* by Ada Lovelace.*Changed here/u,
		);
		await expect(rows[1]).toHaveTextContent(
			"Practice under Limiting work to one thing and Writing maintainable code.",
		);
		await expect(
			canvas.getByRole("link", { name: "Keep functions small and single-purpose" }),
		).toHaveAttribute("href", "?entry=keep-functions-small");
		await expect(competencyNames(canvasElement)).toHaveLength(0);
		await expect(canvas.queryByRole("button", { name: /^Reorder/u })).toBeNull();

		await userEvent.click(canvas.getByRole("button", { name: "Clear search" }));
		await expect(competencyNames(canvasElement)).toHaveLength(4);
		await expect(canvas.queryByRole("status")).toBeNull();
		await expect(filter).toHaveFocus();
	},
});

/** A competency is found by its name too, and stands before the practices. */
export const FilterFindsACompetency = meta.story({
	args: { nameFilter: "test" },
	play: async ({ canvas }) => {
		const rows = canvas.getAllByRole("listitem");
		await expect(rows).toHaveLength(2);
		await expect(rows[0]).toHaveTextContent(
			/Testing your changes.*Competency with 1 practice\..*Archived/u,
		);
		await expect(rows[1]).toHaveTextContent(/Test what you change.*Archived/u);
	},
});

/** Nothing has the typed letters in its name. */
export const FilterFindsNothing = meta.story({
	args: { nameFilter: "deploy" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent(
			"No competency or practice has this in its name.",
		);
		await expect(canvas.queryByRole("list")).toBeNull();
	},
});

/** Other is sorted by name, so a practice there has no grip and no order to change. */
export const NoOrderUnderOther = meta.story({
	play: async ({ canvas, userEvent }) => {
		await expect(
			canvas.queryByRole("button", { name: "Reorder Ask early when you are stuck" }),
		).toBeNull();
		await expect(
			canvas.getByRole("button", { name: "Reorder Keep the issue to one concern" }),
		).toBeVisible();
		const menu = await openActions(canvas, userEvent, "Ask early when you are stuck");
		await expect(menu.getByRole("menuitem", { name: "Move up" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(menu.getByRole("menuitem", { name: "Move down" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/** A practice of the catalog whose competency the workspace did not take. */
const takenAlone: ManagedEntry = {
	...entryByKey("ask-early"),
	key: "review-in-small-steps",
	name: "Review in small steps",
	origin: "CATALOG",
};

/**
 * An admin took one practice from the catalog without its competency. Its row under Other names
 * the competency, so the admin knows what to take to give it its place.
 */
export const TakenWithoutItsCompetency = meta.story({
	args: {
		state: { status: "ready", entries: [...managedEntries, takenAlone] },
		missingCompetencies: new Map([[takenAlone.key, ["Reviewing the work of others"]]]),
	},
	play: async ({ canvas }) => {
		// Only the practice of the catalog says it, under its own name.
		const reason = canvas.getByText(/not in this workspace$/u);
		await expect(reason).toHaveTextContent(
			"Its competency Reviewing the work of others is not in this workspace",
		);
		await expect(precedes(canvas.getByRole("link", { name: takenAlone.name }), reason)).toBe(true);
	},
});

/** One Save is one write: the practice leaves one competency and joins another together. */
export const ChooseCompetencies = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const menu = await openActions(canvas, userEvent, "Keep the issue to one concern");
		await userEvent.click(menu.getByRole("menuitem", { name: "Choose competencies" }));
		const dialog = within(
			await screen.findByRole("dialog", { name: "Competencies of Keep the issue to one concern" }),
		);
		const from = dialog.getByRole("checkbox", { name: "Limiting work to one thing" });
		await expect(from).toBeChecked();
		await userEvent.click(from);
		await userEvent.click(dialog.getByRole("checkbox", { name: "Writing maintainable code" }));
		await userEvent.click(dialog.getByRole("button", { name: "Save" }));
		await expect(args.onSetCompetencies).toHaveBeenCalledWith(
			expect.objectContaining({ key: "keep-the-issue-to-one-concern" }),
			{ from: ["limiting-work-to-one-thing"], to: ["writing-maintainable-code"] },
		);
		await waitFor(async () => expect(screen.queryByRole("dialog")).toBeNull());
	},
});

/** A criterion, a Check or a Finding names this practice, so the server would refuse to delete it. */
export const NamedPracticeOffersNoDelete = meta.story({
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

/** An archived practice comes back with Restore. A practice that was never published has nothing to archive. */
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
		await expect(args.onDelete).toHaveBeenCalledWith(
			expect.objectContaining({ key: "pair-on-risky-changes" }),
		);
	},
});

const offered = (keys: readonly string[]): ManagedEntry[] =>
	managedEntries.map((entry) =>
		keys.includes(entry.key) ? { ...entry, releaseOffered: true } : entry,
	);

/** The catalog speaks once, above the list, with the names. Nothing changes until the admin decides. */
export const NewTextInTheCatalog = meta.story({
	args: {
		state: {
			status: "ready",
			entries: offered(["keep-the-change-reviewable", "writing-maintainable-code"]),
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				"The catalog has a new text for Writing maintainable code and Keep the change reviewable",
			),
		).toBeVisible();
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
		await expect(canvas.getByText(/, Testing your changes and 8 more$/u)).toBeVisible();
	},
});

/** A change is on its way for one practice and for the order of the competencies. Their controls wait. */
export const Saving = meta.story({
	args: {
		pending: { competencyOrder: true, keys: new Set(["keep-the-issue-to-one-concern"]) },
	},
	play: async ({ canvas, userEvent }) => {
		await expect(
			canvas.getByRole("button", { name: "Reorder Limiting work to one thing" }),
		).toHaveAttribute("aria-disabled", "true");
		const menu = await openActions(canvas, userEvent, "Keep the issue to one concern");
		await expect(menu.getByRole("menuitem", { name: "Choose competencies" })).toHaveAttribute(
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
				releaseOffered: entry.key === "keep-the-change-reviewable",
				material: entry.material.map((ref) => ({ ...ref, name: `${ref.name}: ${longName}` })),
				competencies: entry.competencies.map((ref) => ({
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
		await expect(canvas.getByRole("heading", { name: "Nothing to learn here yet" })).toBeVisible();
		await expect(canvas.getAllByRole("link", { name: "Take from the catalog" })[1]).toHaveAttribute(
			"href",
			"?page=catalog",
		);
	},
});

/** Only competencies, none with a practice. Each says so, and Other stays empty. */
export const CompetenciesWithoutPractices = meta.story({
	args: {
		state: {
			status: "ready",
			entries: [
				{ ...entryByKey("limiting-work-to-one-thing"), material: [] },
				{ ...entryByKey("writing-maintainable-code"), material: [] },
			],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText("No practices here yet")).toHaveLength(2);
		await expect(canvas.getByText("Every practice has a competency")).toBeVisible();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("region", { name: "Loading competencies and practices" }),
		).toBeVisible();
	},
});

/** The read failed. The page says so in place of the list and offers to read again. */
export const LoadError = meta.story({
	args: { state: { status: "error", error: { status: 500 }, pending: false, onRetry: fn() } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent(
			"We could not load competencies and practices",
		);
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
		await expect(canvas.getByRole("link", { name: "Ask early when you are stuck" })).toBeVisible();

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
