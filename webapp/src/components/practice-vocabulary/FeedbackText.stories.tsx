import type { Meta, StoryObj } from "@storybook/react";
import { expect, fn, userEvent } from "storybook/test";

import {
	conversation,
	groups,
	packagingGroup,
	pullRequest,
} from "@/stories/practice-profile-story-mock-data";
import { expectNoPageOverflow } from "@/stories/reflow";

import { group, practice, text, work } from "./feedback-text";
import { FeedbackText } from "./FeedbackText";

const PRACTICE_NAME = "Scope one reviewable change";
const PRACTICE_SLUG = "scope-one-reviewable-change";

/** Every segment kind in one sentence: words, a practice, a group, work with and without a page. */
const SENTENCE = [
	text("On "),
	work(pullRequest(22)),
	text(" you kept to "),
	practice(PRACTICE_SLUG, PRACTICE_NAME),
	text(", the way of working "),
	group(packagingGroup.slug, packagingGroup.name),
	text(" is built on, and said so in "),
	work(conversation("#releases")),
	text("."),
];

const meta = {
	component: FeedbackText,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		segments: SENTENCE,
		groups,
		as: "p",
		className: "mx-auto max-w-xl text-sm",
		onOpenPractice: fn(),
		onOpenGroup: fn(),
	},
} satisfies Meta<typeof FeedbackText>;

export default meta;
type Story = StoryObj<typeof meta>;

/**
 * With somewhere to open each name, the practice and the group are controls a keyboard reaches,
 * and only work that carries the provider's page is a link.
 */
export const Openable: Story = {
	play: async ({ args, canvas }) => {
		const workLink = canvas.getByRole("link", { name: "#22 (opens in a new tab)" });
		await expect(workLink).toHaveAttribute("href", expect.stringContaining("/pull/22"));
		await expect(workLink).toHaveAttribute("target", "_blank");
		// A conversation carries no page, so it stays a word rather than a link that goes nowhere.
		await expect(canvas.queryByRole("link", { name: "#releases" })).toBeNull();
		await expect(canvas.getByText("#releases")).toBeVisible();

		await userEvent.click(canvas.getByRole("button", { name: PRACTICE_NAME }));
		await expect(args.onOpenPractice).toHaveBeenCalledWith(PRACTICE_SLUG);

		await userEvent.click(canvas.getByRole("button", { name: packagingGroup.name }));
		await expect(args.onOpenGroup).toHaveBeenCalledWith(packagingGroup.slug);
	},
};

/** With nowhere to open them, the practice and the group are words; the work link stays a link. */
export const NothingToOpen: Story = {
	args: { onOpenPractice: undefined, onOpenGroup: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.queryAllByRole("button")).toStrictEqual([]);
		await expect(canvas.getByText(PRACTICE_NAME)).toBeVisible();
		await expect(canvas.getByText(packagingGroup.name)).toBeVisible();
		await expect(canvas.getAllByRole("link")).toHaveLength(1);
	},
};

/**
 * A group the workspace's list no longer carries still reads as the group it is: the catalog's
 * folder and grey rather than a name whose colour went missing.
 */
export const GroupNotInTheWorkspace: Story = {
	args: {
		segments: [
			text("This came out of "),
			group("retired-group", "Reviewing in the open"),
			text("."),
		],
	},
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Reviewing in the open" }));
		await expect(args.onOpenGroup).toHaveBeenCalledWith("retired-group");
	},
};

/** The full stop after a work link stays on the link's line on a narrow screen. */
export const StopAfterAWorkLink: Story = {
	args: {
		segments: [
			text("Your standing is now Needs attention after "),
			work(pullRequest(21)),
			text("."),
		],
	},
	globals: { viewport: { value: "phone390" } },
	play: async ({ canvas }) => {
		const link = canvas.getByRole("link", { name: "#21 (opens in a new tab)" });
		const held = link.parentElement;
		await expect(held).toHaveClass("whitespace-nowrap");
		await expect(held?.lastChild?.textContent).toBe(".");
		// The stop is not repeated in the text after the link.
		await expect(held?.parentElement?.textContent.endsWith("tab).")).toBe(true);
	},
};

const LONGEST_PRACTICE_NAME =
	"Explain significant decisions where the reasoning cannot be recovered from the diff alone";

/**
 * The longest practice name in running text at 320 px, with a mark of punctuation after it: the
 * plain gray pill keeps to the page and its name truncates, so nothing runs off the page.
 */
export const LongestPracticeInText: Story = {
	args: {
		segments: [text("You kept to "), practice(PRACTICE_SLUG, LONGEST_PRACTICE_NAME), text(".")],
	},
	parameters: {
		chromatic: { viewports: [320] },
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ args, canvas }) => {
		await expectNoPageOverflow();
		const name = canvas.getByText(LONGEST_PRACTICE_NAME);
		await expect(name.scrollWidth).toBeGreaterThan(name.clientWidth);
		// The plain gray pill of running text, with no group mark before the name.
		await expect(name.closest("[data-slot=badge]")).not.toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: LONGEST_PRACTICE_NAME }));
		await expect(args.onOpenPractice).toHaveBeenCalledWith(PRACTICE_SLUG);
	},
};

/** The same sentence with nowhere to open the practice: a word that still keeps to the page. */
export const LongestPracticeInTextPlain: Story = {
	...LongestPracticeInText,
	args: { ...LongestPracticeInText.args, onOpenPractice: undefined },
	play: async ({ canvas }) => {
		await expectNoPageOverflow();
		await expect(canvas.queryByRole("button")).toBeNull();
		const name = canvas.getByText(LONGEST_PRACTICE_NAME);
		await expect(name.scrollWidth).toBeGreaterThan(name.clientWidth);
	},
};
