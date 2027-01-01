import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { PageBackLink } from "@/components/patterns/details/PageBack";
import { withStandardPage } from "@/stories/decorators";
import { expectDismissed, expectSettledVisible } from "@/stories/overlay";
import { expectNoPageOverflow } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";

import type { CatalogItem, CatalogRef } from "./learning-api";
import { catalogItems, offeredPractice, takenCatalogItems } from "./learning-fixtures";
import { TakeFromCatalogPage } from "./TakeFromCatalogPage";

const meta = preview.meta({
	component: TakeFromCatalogPage,
	parameters: { layout: "fullscreen" },
	decorators: [withStandardPage],
	args: {
		back: <PageBackLink render={<a href="?page=learning" />}>Back to Learning</PageBackLink>,
		state: { status: "ready", items: catalogItems },
		pendingKey: null,
		onTake: fn(),
		archivedKeys: new Set<string>(),
		onRestore: fn(),
		reading: null,
		onRead: fn(),
		onCloseReading: fn(),
	},
});

/** What the server does with a take: a competency brings its practices, except one whose key is in use. */
function take(items: readonly CatalogItem[], entry: CatalogRef): CatalogItem[] {
	const brought = new Set([
		entry.key,
		...(items.find((item) => item.key === entry.key)?.material ?? [])
			.filter((practice) => !practice.keyInUse)
			.map((practice) => practice.key),
	]);
	const taken = <T extends CatalogRef>(candidate: T): T =>
		brought.has(candidate.key) ? { ...candidate, taken: true } : candidate;
	return items.map((item) => ({ ...taken(item), material: item.material.map(taken) }));
}

/**
 * The workspace has the first competency and two of its practices, so only the third can be taken.
 * It does not have the second competency. Two practices stand under no competency.
 */
export const Default = meta.story({
	play: async ({ args, canvas }) => {
		const first = within(canvas.getByRole("region", { name: "Limiting work to one thing" }));
		await expect(first.getAllByRole("listitem")).toHaveLength(3);
		await expect(first.getAllByText("Taken")).toHaveLength(3);
		await expect(first.queryByRole("button", { name: /^Take with/u })).toBeNull();
		await expect(first.getAllByRole("button", { name: /^Read/u })).toHaveLength(1);

		const second = within(canvas.getByRole("region", { name: "Reviewing the work of others" }));
		await expect(
			second.getByRole("button", { name: "Take with 2 practices Reviewing the work of others" }),
		).toBeVisible();
		await expect(second.getByText(/of this workspace has the key/u)).toHaveTextContent(
			"A competency or a practice of this workspace has the key ask-early. This practice of the catalog cannot be taken while it does.",
		);
		await expect(second.queryByRole("button", { name: "Take Ask early" })).toBeNull();
		await expect(
			second.getByRole("button", { name: "Read Reviewing the work of others" }),
		).toBeVisible();
		await expect(second.getByRole("button", { name: "Read Ask early" })).toBeVisible();

		const loose = within(canvas.getByRole("region", { name: "Without a competency" }));
		await expect(loose.getAllByRole("listitem")).toHaveLength(2);
		await userEvent.click(loose.getByRole("button", { name: "Take Write the decision down" }));
		await expect(args.onTake).toHaveBeenCalledWith(
			expect.objectContaining({ key: "write-the-decision-down" }),
		);
	},
});

function TakingPage(args: Parameters<typeof TakeFromCatalogPage>[0]) {
	return (
		<Stateful initial={catalogItems}>
			{(items, setItems) => (
				<TakeFromCatalogPage
					{...args}
					state={{ status: "ready", items }}
					onTake={(entry) => {
						args.onTake(entry);
						setItems(take(items, entry));
					}}
				/>
			)}
		</Stateful>
	);
}

/**
 * A competency comes with its practices. The practice whose key the workspace uses stays out. The
 * heading of the competency takes the focus that the button had.
 */
export const TakeACompetency = meta.story({
	render: (args) => <TakingPage {...args} />,
	play: async ({ canvas }) => {
		const second = within(canvas.getByRole("region", { name: "Reviewing the work of others" }));
		await userEvent.click(second.getByRole("button", { name: /^Take with 2 practices/u }));
		await waitFor(async () => {
			await expect(second.getAllByText("Taken")).toHaveLength(3);
		});
		await expect(second.getAllByRole("button")).toHaveLength(1);
		await expect(second.getByRole("button", { name: "Read Ask early" })).toBeVisible();
		await expect(second.getByText(/of this workspace has the key/u)).toBeVisible();
		await waitFor(async () => {
			await expect(
				canvas.getByRole("heading", { name: "Reviewing the work of others" }),
			).toHaveFocus();
		});
	},
});

/** When the last practice of a competency is taken, its rows give way to one line. */
export const TakeOnePractice = meta.story({
	render: (args) => <TakingPage {...args} />,
	play: async ({ canvas }) => {
		const first = within(canvas.getByRole("region", { name: "Limiting work to one thing" }));
		await userEvent.click(
			first.getByRole("button", { name: "Take Split a large change before review" }),
		);
		await expect(await first.findByText("With 3 practices, all taken.")).toBeVisible();
		await expect(first.queryByRole("list")).toBeNull();
		await waitFor(async () => {
			await expect(
				canvas.getByRole("heading", { name: "Limiting work to one thing" }),
			).toHaveFocus();
		});
	},
});

function ReadingPage(args: Parameters<typeof TakeFromCatalogPage>[0]) {
	return (
		<Stateful initial={{ items: catalogItems, reading: null as CatalogRef | null }}>
			{({ items, reading }, setState) => (
				<TakeFromCatalogPage
					{...args}
					state={{ status: "ready", items }}
					reading={
						reading === null
							? null
							: { entry: reading, text: { status: "ready", offered: offeredPractice } }
					}
					onRead={(entry) => setState({ items, reading: entry })}
					onCloseReading={() => setState({ items, reading: null })}
					onTake={(entry) => {
						args.onTake(entry);
						setState({ items: take(items, entry), reading: null });
					}}
				/>
			)}
		</Stateful>
	);
}

const openText = async (canvas: { getByRole: typeof screen.getByRole }) => {
	const read = canvas.getByRole("button", { name: "Read Split a large change before review" });
	await userEvent.click(read);
	const sheet = within(
		await screen.findByRole("dialog", { name: "Split a large change before review" }),
	);
	await expectSettledVisible(sheet.getByRole("heading", { level: 3, name: "How to do it" }));
	return { read, sheet };
};

/** Members see a taken text at once, so an admin reads it first. Close returns to the list. */
export const ReadAText = meta.story({
	render: (args) => <ReadingPage {...args} />,
	play: async ({ args, canvas }) => {
		const { read, sheet } = await openText(canvas);
		await userEvent.click(sheet.getByRole("button", { name: "Close" }));
		await expectDismissed("dialog");
		await expect(args.onTake).not.toHaveBeenCalled();
		await waitFor(async () => {
			await expect(read).toHaveFocus();
		});
	},
});

/**
 * The take from the sheet closes it. The button that opened the sheet is gone with its row, so the
 * heading of the competency takes the focus, as after a take from the row.
 */
export const TakeFromTheText = meta.story({
	render: (args) => <ReadingPage {...args} />,
	play: async ({ args, canvas }) => {
		const { sheet } = await openText(canvas);
		await userEvent.click(sheet.getByRole("button", { name: "Take" }));
		await expect(args.onTake).toHaveBeenCalledWith(
			expect.objectContaining({ key: "split-a-large-change" }),
		);
		await expectDismissed("dialog");
		await expect(await canvas.findByText("With 3 practices, all taken.")).toBeVisible();
		await waitFor(async () => {
			await expect(
				canvas.getByRole("heading", { name: "Limiting work to one thing" }),
			).toHaveFocus();
		});
	},
});

/**
 * The workspace took a practice and archived it later. The catalog calls it taken, and a second
 * take would leave it archived, so the row restores it. The competency keeps its rows for it.
 */
export const ArchivedInTheWorkspace = meta.story({
	args: { state: { status: "ready", items: takenCatalogItems } },
	render: (args) => (
		<Stateful initial={new Set(["keep-the-issue-to-one-concern"])}>
			{(archivedKeys, setArchivedKeys) => (
				<TakeFromCatalogPage
					{...args}
					archivedKeys={archivedKeys}
					onRestore={(entry) => {
						args.onRestore(entry);
						setArchivedKeys(new Set());
					}}
				/>
			)}
		</Stateful>
	),
	play: async ({ args, canvas }) => {
		const first = within(canvas.getByRole("region", { name: "Limiting work to one thing" }));
		const rows = first.getAllByRole("listitem");
		await expect(rows).toHaveLength(3);
		await expect(rows[1]).toHaveTextContent(/Taken, archived/u);
		await expect(rows[1]).toHaveTextContent("Members see it again as soon as you restore it.");
		await expect(first.getAllByRole("button")).toHaveLength(1);
		await userEvent.click(
			first.getByRole("button", { name: "Restore Keep the issue to one concern" }),
		);
		await expect(args.onRestore).toHaveBeenCalledWith(
			expect.objectContaining({ key: "keep-the-issue-to-one-concern" }),
		);
		await expect(await first.findByText("With 3 practices, all taken.")).toBeVisible();
		await waitFor(async () => {
			await expect(
				canvas.getByRole("heading", { name: "Limiting work to one thing" }),
			).toHaveFocus();
		});
	},
});

/** An archived competency is restored from its heading. Its practices are a matter of their own. */
export const ArchivedCompetency = meta.story({
	args: { archivedKeys: new Set(["limiting-work-to-one-thing"]) },
	play: async ({ args, canvas }) => {
		const first = within(canvas.getByRole("region", { name: "Limiting work to one thing" }));
		await expect(first.getAllByText("Taken, archived")).toHaveLength(1);
		await expect(
			first.getAllByText("Members see it again as soon as you restore it."),
		).toHaveLength(1);
		await userEvent.click(
			first.getByRole("button", { name: "Restore Limiting work to one thing" }),
		);
		await expect(args.onRestore).toHaveBeenCalledWith(
			expect.objectContaining({ key: "limiting-work-to-one-thing" }),
		);
	},
});

/** While an entry is on its way, no second one starts. */
export const Taking = meta.story({
	args: { pendingKey: "reviewing-the-work-of-others" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: /^Take with 2 practices/u })).toHaveAttribute(
			"aria-busy",
			"true",
		);
		await expect(
			canvas.getByRole("button", { name: "Take Write the decision down" }),
		).toBeDisabled();
	},
});

/** The workspace wrote a competency of its own with the key of the catalog's. Its practices can still be taken. */
export const CompetencyKeyInUse = meta.story({
	args: {
		state: {
			status: "ready",
			items: catalogItems.map((item) =>
				item.key === "reviewing-the-work-of-others" ? { ...item, keyInUse: true } : item,
			),
		},
	},
	play: async ({ canvas }) => {
		const second = within(canvas.getByRole("region", { name: "Reviewing the work of others" }));
		await expect(second.getByText(/This competency of the catalog cannot be taken/u)).toBeVisible();
		await expect(second.queryByRole("button", { name: /^Take with/u })).toBeNull();
		await expect(
			second.getByRole("button", { name: "Take Say why in a review comment" }),
		).toBeEnabled();
	},
});

/** A competency that is here with all its practices shows one line in place of its rows. */
export const EverythingTaken = meta.story({
	args: { state: { status: "ready", items: takenCatalogItems } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("This workspace has everything that the catalog offers."),
		).toBeVisible();
		await expect(canvas.queryByRole("button")).toBeNull();
		await expect(canvas.getByText("With 3 practices, all taken.")).toBeVisible();
		await expect(canvas.getByText("With 2 practices, all taken.")).toBeVisible();
		await expect(
			within(canvas.getByRole("region", { name: "Without a competency" })).getAllByText("Taken"),
		).toHaveLength(2);
	},
});

export const EmptyCatalog = meta.story({
	args: { state: { status: "ready", items: [] } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { level: 2, name: "The catalog offers nothing yet" }),
		).toBeVisible();
	},
});

const longName =
	"Explaining the reasons for a decision so that a teammate who joins next quarter can still follow it without asking";

/** A long name and a long summary wrap beside the button. */
export const LongNames = meta.story({
	args: {
		state: {
			status: "ready",
			items: catalogItems.map((item) => ({
				...item,
				name: `${item.name}: ${longName}`,
				summary: `${item.summary} ${longName}. ${longName}.`,
				material: item.material.map((entry) => ({ ...entry, name: `${entry.name}: ${longName}` })),
			})),
		},
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("button", { name: /^Take/u }).length).toBeGreaterThan(3);
		await expectNoPageOverflow();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("region", { name: "Loading the catalog" })).toBeVisible();
	},
});

export const LoadError = meta.story({
	args: { state: { status: "error", error: { status: 500 }, pending: false, onRetry: fn() } },
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(args.state.status === "error" && args.state.onRetry).toHaveBeenCalledOnce();
	},
});

/** A member who opens the address of this page reads why it is empty, and gets no Retry. */
export const NoPermission = meta.story({
	args: { state: { status: "error", error: { status: 403 }, pending: false, onRetry: fn() } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Retry" })).toBeNull();
	},
});
