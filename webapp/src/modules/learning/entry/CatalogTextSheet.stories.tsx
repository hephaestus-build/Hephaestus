import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import { expectSettledVisible } from "@/stories/overlay";
import { expectNoPageOverflow } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";

import { CatalogTextSheet } from "./CatalogTextSheet";
import { catalogItems, offeredCompetency, offeredPractice } from "./manage-examples";
import { canTake, helpersOf } from "./what-helps";

const listed = ({ key, kind, type, taken, keyInUse, text }: typeof offeredPractice) => ({
	key,
	kind,
	type,
	name: text.name,
	taken,
	keyInUse,
});

const meta = preview.meta({
	component: CatalogTextSheet,
	parameters: { layout: "centered", docs: isolatedDocs },
	args: {
		entry: listed(offeredPractice),
		text: { status: "ready", offered: offeredPractice },
		along: [],
		pending: false,
		disabled: false,
		onTake: fn(),
		onOpenChange: fn(),
	},
});

/** A practice reads as members will read it: the summary, then the page with its picture. */
export const Default = meta.story({
	play: async ({ args, userEvent }) => {
		const sheet = within(await screen.findByRole("dialog", { name: offeredPractice.text.name }));
		await expectSettledVisible(sheet.getByText("Practice of the catalog"));
		const text = within(sheet.getByRole("region", { name: "Text of the practice" }));
		await expect(text.getByText(offeredPractice.text.summary)).toBeVisible();
		await expect(text.getByRole("heading", { level: 3, name: "How to do it" })).toBeVisible();
		await expect(
			text.getByRole("img", { name: "Three commits in the order in which a reader needs them" }),
		).toBeVisible();
		await expect(
			sheet.getByText("Members see it on Learning as soon as you take it."),
		).toBeVisible();
		await userEvent.click(sheet.getByRole("button", { name: "Take" }));
		await expect(args.onTake).toHaveBeenCalledWith(offeredPractice);
	},
});

/** What comes along stands under the text with its type, and the button counts it. */
export const Competency = meta.story({
	args: {
		entry: listed(offeredCompetency),
		text: { status: "ready", offered: offeredCompetency },
		along: helpersOf(offeredCompetency.key, catalogItems).filter(canTake),
	},
	play: async () => {
		const sheet = within(await screen.findByRole("dialog"));
		await expectSettledVisible(sheet.getByText("Competency of the catalog"));
		await expect(sheet.getByRole("region", { name: "Text of the competency" })).toBeVisible();
		await expect(sheet.getByRole("button", { name: "Take with 4 more" })).toBeVisible();
		const along = within(sheet.getByRole("region", { name: "Comes along" }));
		await expect(along.getAllByRole("listitem")).toHaveLength(4);
		await expect(along.getByText("(activity)")).toBeVisible();
	},
});

/** A competency can have a name and a summary only. */
export const WithoutAPage = meta.story({
	args: {
		entry: listed(offeredCompetency),
		text: {
			status: "ready",
			offered: { ...offeredCompetency, text: { ...offeredCompetency.text, page: null } },
		},
	},
	play: async () => {
		const sheet = within(await screen.findByRole("dialog"));
		await expectSettledVisible(sheet.getByText(offeredCompetency.text.summary));
		await expect(sheet.getByRole("button", { name: "Take" })).toBeEnabled();
	},
});

/** Another admin took the entry after the list was read. The sheet offers no second take. */
export const Taken = meta.story({
	args: {
		entry: { ...listed(offeredPractice), taken: true },
		text: { status: "ready", offered: { ...offeredPractice, taken: true } },
	},
	play: async () => {
		const sheet = within(await screen.findByRole("dialog"));
		await expectSettledVisible(
			sheet.getByText("This workspace has it. Its text here can differ from this one."),
		);
		await expect(sheet.queryByRole("button", { name: /^Take/u })).toBeNull();
	},
});

/** An entry of the workspace has this key, so the catalog's practice cannot be taken. */
export const KeyInUse = meta.story({
	args: {
		entry: { ...listed(offeredPractice), keyInUse: true },
		text: { status: "ready", offered: { ...offeredPractice, keyInUse: true } },
	},
	play: async () => {
		const sheet = within(await screen.findByRole("dialog"));
		await expectSettledVisible(sheet.getByText(/of this workspace has the key/u));
		await expect(sheet.queryByRole("button", { name: /^Take/u })).toBeNull();
	},
});

/** The press after which the text is another one. The button that continues takes the focus. */
async function takeATextThatChanged(
	sheet: Pick<typeof screen, "getByRole" | "findByText">,
	userEvent: { click: (element: Element) => Promise<void> },
) {
	await userEvent.click(sheet.getByRole("button", { name: "Take" }));
	await expect(await sheet.findByText("The catalog changed this while you read it")).toBeVisible();
	const again = sheet.getByRole("button", { name: "Continue with this text" });
	await waitFor(async () => {
		await expect(again).toHaveFocus();
	});
	return again;
}

const releasedAgain = {
	...offeredPractice,
	offeredTag: "v2.5.0",
	text: {
		...offeredPractice.text,
		summary: "Three small changes are read. One large change is skimmed.",
	},
};

/**
 * The server refused the take, because the catalog had another text by then, and the route read
 * the text again. The sheet shows the new text and takes nothing. It offers the take again when the
 * admin asks for it.
 */
export const ChangedBeforeTheTake = meta.story({
	render: (args) => (
		<Stateful initial={offeredPractice}>
			{(offered, setOffered) => (
				<CatalogTextSheet
					{...args}
					text={{ status: "ready", offered }}
					onTake={(read) => {
						args.onTake(read);
						setOffered(releasedAgain);
					}}
				/>
			)}
		</Stateful>
	),
	play: async ({ userEvent }) => {
		const sheet = within(await screen.findByRole("dialog"));
		await takeATextThatChanged(sheet, userEvent);
		await expect(sheet.getByText(releasedAgain.text.summary)).toBeVisible();
		await expect(sheet.queryByRole("button", { name: "Take" })).toBeNull();
	},
});

/** After the admin read the new text, the take is for that text. */
export const TakeTheChangedText = meta.story({
	render: ChangedBeforeTheTake.input.render,
	play: async ({ args, userEvent }) => {
		const sheet = within(await screen.findByRole("dialog"));
		await userEvent.click(await takeATextThatChanged(sheet, userEvent));
		await expect(sheet.queryByText("The catalog changed this while you read it")).toBeNull();
		await userEvent.click(sheet.getByRole("button", { name: "Take" }));
		await expect(args.onTake).toHaveBeenLastCalledWith(releasedAgain);
	},
});

export const Taking = meta.story({
	args: { pending: true, disabled: true },
	play: async () => {
		const sheet = within(await screen.findByRole("dialog"));
		await expect(sheet.getByRole("button", { name: "Take" })).toHaveAttribute("aria-busy", "true");
	},
});

/** The name comes from the list, so the sheet has its title before the text arrives. */
export const Loading = meta.story({
	args: { text: { status: "loading" } },
	play: async () => {
		const sheet = within(await screen.findByRole("dialog", { name: offeredPractice.text.name }));
		await expect(sheet.queryByRole("button", { name: /^Take/u })).toBeNull();
	},
});

/** Without its text, an entry cannot be taken from here. */
export const LoadError = meta.story({
	args: { text: { status: "error", error: { status: 500 }, pending: false, onRetry: fn() } },
	play: async ({ args, userEvent }) => {
		const sheet = within(await screen.findByRole("dialog"));
		await expectSettledVisible(await sheet.findByText("We could not load this text"));
		await expect(sheet.queryByRole("button", { name: /^Take/u })).toBeNull();
		await userEvent.click(sheet.getByRole("button", { name: "Retry" }));
		await expect(args.text.status === "error" && args.text.onRetry).toHaveBeenCalledOnce();
	},
});

/** A later read failed. The last text stays, and the sheet says that it can be old. */
export const RefreshFailed = meta.story({
	args: {
		text: {
			status: "ready",
			offered: offeredPractice,
			refreshFailure: { error: { status: 500 }, pending: false, onRetry: fn() },
		},
	},
	play: async () => {
		const sheet = within(await screen.findByRole("dialog"));
		await expectSettledVisible(await sheet.findByText("We could not refresh this text"));
		await expect(sheet.getByRole("button", { name: "Retry" })).toBeVisible();
		await expect(sheet.getByRole("button", { name: "Take" })).toBeVisible();
	},
});

/** The server refuses the read of a member. */
export const NoPermission = meta.story({
	args: { text: { status: "error", error: { status: 403 }, pending: false, onRetry: fn() } },
	play: async () => {
		const sheet = within(await screen.findByRole("dialog"));
		await expectSettledVisible(await sheet.findByRole("alert"));
		await expect(sheet.queryByRole("button", { name: "Retry" })).toBeNull();
	},
});

const longName =
	"Split a large change before review so that a teammate who joins next quarter can still follow each step without asking";

/** A long name wraps in the title, and a long page scrolls between the title and the button. */
export const LongText = meta.story({
	args: {
		entry: { ...listed(offeredPractice), name: longName },
		text: {
			status: "ready",
			offered: {
				...offeredPractice,
				text: {
					...offeredPractice.text,
					name: longName,
					summary: `${offeredPractice.text.summary} ${longName}.`,
					page: Array.from({ length: 6 }, () => offeredPractice.text.page).join("\n\n"),
				},
			},
		},
	},
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		const sheet = within(await screen.findByRole("dialog", { name: longName }));
		await expectSettledVisible(sheet.getByRole("button", { name: "Take" }));
		const text = sheet.getByRole("region", { name: "Text of the practice" });
		await expect(text.scrollHeight).toBeGreaterThan(text.clientHeight);
		await expectNoPageOverflow();
	},
});

export const Close = meta.story({
	play: async ({ args, userEvent }) => {
		const sheet = within(await screen.findByRole("dialog"));
		await userEvent.click(sheet.getByRole("button", { name: "Close" }));
		await expect(args.onOpenChange).toHaveBeenCalledWith(false, expect.anything());
	},
});
