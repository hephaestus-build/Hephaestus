import { expect, fn, type screen, userEvent, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";
import type { LearningRelease } from "@/api/types.gen";

import { PageBackLink } from "@/components/patterns/details/PageBack";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";

import { LearningReleasesPage } from "./LearningReleasesPage";
import { releases } from "./manage-examples";

const [changedPractice, newSummary, newPage] = releases;
if (changedPractice === undefined || newSummary === undefined || newPage === undefined) {
	throw new Error("The Learning fixtures have fewer than three releases");
}

const meta = preview.meta({
	component: LearningReleasesPage,
	tags: ["page"],
	parameters: { layout: "fullscreen" },
	decorators: [withStandardPage],
	args: {
		back: <PageBackLink render={<a href="?page=learning" />}>Back to Learning</PageBackLink>,
		state: { status: "ready", releases },
		pending: null,
		changedKey: null,
		entryLink: (release: LearningRelease) => <a href={`?entry=${release.key}`} />,
		onTake: fn(),
		onKeep: fn(),
	},
});

/**
 * Three new texts. The first is open: the workspace changed that practice and has a draft of it, so
 * the page says what taking the new text does to both.
 */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { level: 1, name: "New texts of the catalog" }),
		).toBeVisible();
		const first = canvas.getByRole("button", { name: /^Keep each commit to one logical change/u });
		await expect(first).toHaveAttribute("aria-expanded", "true");
		await expect(first).toHaveTextContent("Changed here");
		await expect(first).toHaveTextContent("Practice · New summary, page and pictures");
		await expect(
			canvas.getByRole("button", { name: /^Limiting work to one thing/u }),
		).toHaveTextContent("Competency · New name and page");

		await expect(canvas.getByText("This text was changed in this workspace")).toBeVisible();
		// The page does not push an admin to replace the words of the workspace.
		await expect(canvas.getByRole("button", { name: "Take the new text" })).toHaveAttribute(
			"data-variant",
			"outline",
		);
		await expect(
			canvas.getByText("Your draft stays. If you publish it later, it replaces this text."),
		).toBeVisible();
		await expect(canvas.getByRole("group", { name: "Page" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Open the practice" })).toHaveAttribute(
			"href",
			`?entry=${changedPractice.key}`,
		);
	},
});

/** "Compare" on the page of a practice opens its new text, not the first of the list. */
export const OpenedFromAnEntry = meta.story({
	args: { openKey: newSummary.key },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("button", { name: /^Keep the change reviewable/u }),
		).toHaveAttribute("aria-expanded", "true");
		await expect(canvas.queryByText("This text was changed in this workspace")).toBeNull();
		await expect(canvas.getByRole("button", { name: "Take the new text" })).toHaveAttribute(
			"data-variant",
			"default",
		);
		await expect(canvas.queryByText(/^Your draft stays/u)).toBeNull();
		await expect(canvas.getAllByRole("group")).toHaveLength(1);
	},
});

/** The new page reads as members will read it, with its pictures. */
export const ReadTheNewPage = meta.story({
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByText("Read the new page"));
		await expect(
			await canvas.findByRole("heading", { level: 3, name: "When a commit grows" }),
		).toBeVisible();
		await expect(
			canvas.getByRole("img", { name: "Two commits side by side, each with one purpose" }),
		).toBeVisible();
	},
});

function DecidingPage(args: Parameters<typeof LearningReleasesPage>[0]) {
	return (
		<Stateful initial={releases}>
			{(waiting, setWaiting) => {
				const without = (decided: LearningRelease) =>
					setWaiting(waiting.filter((release) => release.key !== decided.key));
				return (
					<LearningReleasesPage
						{...args}
						state={{ status: "ready", releases: waiting }}
						onTake={(release) => {
							args.onTake(release);
							without(release);
						}}
						onKeep={(release) => {
							args.onKeep(release);
							without(release);
						}}
					/>
				);
			}}
		</Stateful>
	);
}

/**
 * A decision is made at once. Its text leaves the list, the next one opens, and the title of the
 * page takes the focus that the button had.
 */
export const TakeTheNewText = meta.story({
	render: (args) => <DecidingPage {...args} />,
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Take the new text" }));
		await expect(args.onTake).toHaveBeenCalledWith(changedPractice);
		await waitFor(async () => {
			await expect(canvas.queryByRole("button", { name: /^Keep each commit/u })).toBeNull();
		});
		await expect(
			canvas.getByRole("button", { name: /^Keep the change reviewable/u }),
		).toHaveAttribute("aria-expanded", "true");
		await waitFor(async () => {
			await expect(canvas.getByRole("heading", { level: 1 })).toHaveFocus();
		});
	},
});

/** After the last decision the page says that no text waits. */
export const KeepOurs = meta.story({
	args: { state: { status: "ready", releases: [newSummary] } },
	render: (args) => (
		<Stateful initial={args.state.status === "ready" ? args.state.releases : []}>
			{(waiting, setWaiting) => (
				<LearningReleasesPage
					{...args}
					state={{ status: "ready", releases: waiting }}
					onKeep={(release) => {
						args.onKeep(release);
						setWaiting([]);
					}}
				/>
			)}
		</Stateful>
	),
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Keep ours" }));
		await expect(args.onKeep).toHaveBeenCalledWith(newSummary);
		await expect(await canvas.findByRole("heading", { name: "No new texts" })).toBeVisible();
		await waitFor(async () => {
			await expect(canvas.getByRole("heading", { level: 1 })).toHaveFocus();
		});
	},
});

/** While a decision is on its way, no second one starts. */
export const Deciding = meta.story({
	args: { pending: { key: changedPractice.key, decision: "TAKE" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Take the new text" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
		await expect(canvas.getByRole("button", { name: "Keep ours" })).toBeDisabled();
	},
});

/** The press that the server refuses. The button that asks for the decision again takes the focus. */
async function takeATextThatChanged(canvas: Pick<typeof screen, "getByRole" | "findByText">) {
	await userEvent.click(canvas.getByRole("button", { name: "Take the new text" }));
	await expect(
		await canvas.findByText("This text changed after you opened the page"),
	).toBeVisible();
	const again = canvas.getByRole("button", { name: "Decide on this text" });
	await waitFor(async () => {
		await expect(again).toHaveFocus();
	});
	return again;
}

/** The catalog's text of the first practice after one more release. */
const releasedAgain: LearningRelease = {
	...changedPractice,
	offeredTag: "v2.5.0",
	offered: { ...changedPractice.offered, summary: "One commit holds one change, and says why." },
};

/**
 * The catalog released this practice again while the page was open. The server refused the decision
 * and the page read the list again. It shows the comparison of the texts as they are now, and it
 * offers a decision only after the admin asked for it again.
 */
export const ChangedSinceThePageOpened = meta.story({
	render: (args) => (
		<Stateful initial={false}>
			{(refused, setRefused) => (
				<LearningReleasesPage
					{...args}
					state={{ status: "ready", releases: [refused ? releasedAgain : changedPractice] }}
					changedKey={refused ? changedPractice.key : null}
					onTake={(release) => {
						args.onTake(release);
						setRefused(true);
					}}
				/>
			)}
		</Stateful>
	),
	play: async ({ canvas }) => {
		await takeATextThatChanged(canvas);
		await expect(canvas.queryByRole("button", { name: "Take the new text" })).toBeNull();
		await expect(canvas.queryByRole("button", { name: "Keep ours" })).toBeNull();
	},
});

/** After the new comparison the admin asks for the decision again, and it is for the text on the page. */
export const DecideOnTheChangedText = meta.story({
	render: ChangedSinceThePageOpened.input.render,
	play: async ({ args, canvas }) => {
		await userEvent.click(await takeATextThatChanged(canvas));
		await expect(canvas.queryByText("This text changed after you opened the page")).toBeNull();
		await waitFor(async () => {
			await expect(
				canvas.getByText(/^The text that you do not choose stays/u).parentElement,
			).toHaveFocus();
		});
		await userEvent.click(canvas.getByRole("button", { name: "Take the new text" }));
		await expect(args.onTake).toHaveBeenLastCalledWith(releasedAgain);
	},
});

/** Another admin decided first, so the text that this admin compared is no longer in the list. */
export const DecidedByAnotherAdmin = meta.story({
	args: {
		state: { status: "ready", releases: [newSummary, newPage] },
		changedKey: changedPractice.key,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("That text no longer waits for a decision")).toBeVisible();
		await expect(
			canvas.getByRole("button", { name: /^Keep the change reviewable/u }),
		).toHaveAttribute("aria-expanded", "true");
	},
});

/** The workspace already wrote what the catalog offers now. Both decisions stay possible. */
export const SameTextAsOurs = meta.story({
	args: {
		state: {
			status: "ready",
			releases: [{ ...changedPractice, current: changedPractice.offered, hasDraft: false }],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: /^Keep each commit/u })).toHaveTextContent(
			"Practice · Same text as ours",
		);
		await expect(canvas.getByText("The new text is the same as ours.")).toBeVisible();
		await expect(canvas.queryByText("This text was changed in this workspace")).toBeNull();
		await expect(canvas.getByRole("button", { name: "Keep ours" })).toBeEnabled();
	},
});

/** An admin closes the open text to see the list, and opens another. */
export const OpenAnotherText = meta.story({
	play: async ({ canvas }) => {
		const first = canvas.getByRole("button", { name: /^Keep each commit/u });
		await userEvent.click(first);
		await expect(first).toHaveAttribute("aria-expanded", "false");
		const third = canvas.getByRole("button", { name: /^Limiting work to one thing/u });
		await userEvent.click(third);
		await expect(third).toHaveAttribute("aria-expanded", "true");
		await expect(first).toHaveAttribute("aria-expanded", "false");
		await expect(await canvas.findByRole("link", { name: "Open the competency" })).toBeVisible();
	},
});

export const NoNewTexts = meta.story({
	args: { state: { status: "ready", releases: [] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 2, name: "No new texts" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Back to Learning" })).toBeVisible();
	},
});

const longName =
	"Explaining the reasons for a decision so that a teammate who joins next quarter can still follow it without asking";

/** A long name wraps in the row and in the comparison. */
export const LongNames = meta.story({
	args: {
		state: {
			status: "ready",
			releases: [
				{
					...changedPractice,
					current: { ...changedPractice.current, name: longName, summary: longName },
					offered: { ...changedPractice.offered, name: `${longName}, again` },
				},
				newSummary,
			],
		},
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(
			within(canvas.getByRole("group", { name: "Name" })).getAllByText(/again$/u),
		).toHaveLength(1);
		await expectNoPageOverflow();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("region", { name: "Loading the new texts" })).toBeVisible();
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
