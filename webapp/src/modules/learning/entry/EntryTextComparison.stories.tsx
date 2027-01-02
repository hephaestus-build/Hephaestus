import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";

import { EntryTextComparison } from "./EntryTextComparison";
import { releases } from "./manage-examples";
import { firstText } from "./what-helps";

const [changedPractice, newSummary, newPage] = releases;
if (changedPractice === undefined || newSummary === undefined || newPage === undefined) {
	throw new Error("The Learning fixtures have fewer than three releases");
}

const meta = preview.meta({
	component: EntryTextComparison,
	parameters: { layout: "padded" },
	args: { ours: changedPractice.current, offered: changedPractice.offered },
});

/**
 * A new summary, one sentence of the page written again, a new section and a new picture. The page
 * shows two lines around each difference and counts the lines between them.
 */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("group", { name: "Name" })).toBeNull();
		const summary = within(canvas.getByRole("group", { name: "Summary" }));
		await expect(summary.getByText(/^Each commit does one thing, so a reviewer/u)).toBeVisible();
		await expect(summary.getByText(/A reviewer follows the change one step/u)).toBeVisible();

		const page = within(canvas.getByRole("group", { name: "Page" }));
		await expect(page.getByText(/Each commit tells one step of the change/u)).toBeVisible();
		await expect(page.getByText("## When a commit grows")).toBeVisible();
		await expect(page.getAllByText(/^\d+ lines without a change$/u).length).toBeGreaterThan(0);

		await expect(canvas.getByRole("group", { name: "Pictures" })).toHaveTextContent(
			"two-commits.svg: new",
		);
	},
});

/** A part that does not differ does not show: here only the summary has a new sentence. */
export const OnlyTheSummary = meta.story({
	args: { ours: newSummary.current, offered: newSummary.offered },
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("group")).toHaveLength(1);
		await expect(canvas.getByRole("group", { name: "Summary" })).toHaveTextContent(
			/Ours: A reviewer can read the whole change in one sitting\..*New: A reviewer can read the whole change in one sitting and say what it does\./u,
		);
	},
});

/** What an activity says beside its summary is compared too. A time that is new stands alone. */
export const ActivityFacts = meta.story({
	args: {
		ours: {
			...firstText("ACTIVITY", "Split your next change"),
			pictures: [],
			placeHidden: false,
			doneWhen: "The first part is merged alone.",
		},
		offered: {
			...firstText("ACTIVITY", "Split your next change"),
			pictures: [],
			placeHidden: false,
			doneWhen: "Each part is merged alone.",
			minutes: 30,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("group", { name: "Done when" })).toHaveTextContent(
			/Ours: The first part is merged alone\..*New: Each part is merged alone\./u,
		);
		await expect(canvas.getByRole("group", { name: "Time" })).toHaveTextContent("New: 30 min");
		await expect(canvas.getAllByRole("group")).toHaveLength(2);
	},
});

/** What stands beside the text in the catalog of the instance is compared in the same way. */
export const BesideTheText = meta.story({
	args: {
		ours: newSummary.current,
		offered: newSummary.current,
		beside: [{ label: "Color", ours: "Purple", offered: "Blue" }],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("group")).toHaveTextContent(/Color.*Ours: Purple.*New: Blue/u);
		await expect(canvas.queryByText("The new text is the same as ours.")).toBeNull();
	},
});

/** A competency that had no page gets one, and a new name. */
export const FirstPage = meta.story({
	args: { ours: newPage.current, offered: newPage.offered },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("group", { name: "Name" })).toHaveTextContent(
			/Ours: Limiting work to one thing.*New: Keeping work to one thing/u,
		);
		const page = canvas.getByRole("group", { name: "Page" });
		await expect(page).not.toHaveTextContent("Ours:");
		await expect(within(page).getAllByText(/^New:/u)).toHaveLength(3);
	},
});

/** The catalog drew one picture again and removed another. The page does not name them any more. */
export const Pictures = meta.story({
	args: {
		ours: {
			...newSummary.current,
			pictures: [
				{ fileName: "review-size.svg", svg: "<svg/>", digest: "1" },
				{ fileName: "one-sitting.svg", svg: "<svg/>", digest: "1" },
			],
		},
		offered: {
			...newSummary.current,
			pictures: [{ fileName: "review-size.svg", svg: "<svg><path/></svg>", digest: "2" }],
		},
	},
	play: async ({ canvas }) => {
		const rows = within(canvas.getByRole("group", { name: "Pictures" })).getAllByRole("listitem");
		await expect(rows[0]).toHaveTextContent("review-size.svg: drawn again");
		await expect(rows[1]).toHaveTextContent("one-sitting.svg: no longer there");
	},
});

const manyLines = (word: string) =>
	Array.from({ length: 1200 }, (_line, index) => `${word} line ${index + 1}`).join("\n");

/**
 * Two pages of 1,200 lines that share none. The page does not compare them line by line, and it
 * says so in place of a comparison.
 */
export const PageTooLongToCompare = meta.story({
	args: {
		ours: { ...newSummary.current, page: manyLines("Our") },
		offered: { ...newSummary.current, page: manyLines("New") },
	},
	play: async ({ canvas }) => {
		const page = canvas.getByRole("group", { name: "Page" });
		await expect(page).toHaveTextContent("They are too long to compare line by line");
		await expect(page).not.toHaveTextContent("Ours:");
	},
});

/** The workspace made the same change that the catalog made later. */
export const SameText = meta.story({
	args: { ours: changedPractice.offered, offered: changedPractice.offered },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The new text is the same as ours.")).toBeVisible();
		await expect(canvas.queryByRole("group")).toBeNull();
	},
});

const longLine =
	"Explaining the reasons for a decision so that a teammate who joins next quarter can still follow it without asking, with_a_very_long_identifier_that_has_no_place_to_break_in_the_middle_of_the_line";

/** A long line wraps inside its row, also a word that has no place to break. */
export const LongText = meta.story({
	args: {
		ours: {
			...firstText("PRACTICE", longLine),
			summary: longLine,
			page: longLine,
			pictures: [],
			placeHidden: false,
		},
		offered: {
			...firstText("PRACTICE", `${longLine}, again`),
			summary: `${longLine}, again`,
			page: `${longLine}\n\n${longLine}, again`,
			pictures: [],
			placeHidden: false,
		},
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("group")).toHaveLength(3);
		await expectNoPageOverflow();
	},
});
