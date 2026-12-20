import type { StoryContext } from "@storybook/react-vite";
import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { WRITTEN_BY_HEPHAESTUS } from "@/components/common/WrittenByHephaestusNote";
import { expectSettledVisible } from "@/stories/overlay";
import { NEW_FEEDBACK_CARD } from "@/stories/practice-feedback-cards-story-mock-data";
import { conversation, issue, pullRequest } from "@/stories/practice-profile-story-mock-data";
import { expectNoPageOverflow } from "@/stories/reflow";
import { inStoryYear } from "@/stories/story-clock";
import { themeColor } from "@/stories/theme-color";
import { expectTouchTarget } from "@/test/controls";

import type { CopyCommands } from "@/areas/reviews/vocabulary/copy-commands";
import { CopyOnTheWork, NoCopyOnTheWork } from "@/areas/reviews/vocabulary/CopyOnTheWork";
import type { CopyOnTheWork as CopyOnTheWorkData, CopySummary } from "./copy-on-the-work";
import { text, work } from "./feedback-text";
import {
	type CopyOnlyFeedbackCardEntry,
	isCopyOnly,
	PracticeFeedbackCard,
	PracticeFeedbackCardSkeleton,
	type PracticeFeedbackCardEntry,
	type PracticeFeedbackCardProps,
} from "./PracticeFeedbackCard";

const card = NEW_FEEDBACK_CARD;

/** The headline of a card with its words; a copy-only card has none. */
function headlineOf(entry: PracticeFeedbackCardProps["card"]): string {
	if (isCopyOnly(entry)) {
		throw new Error("A copy-only card has no headline");
	}
	return entry.headline;
}
/** An open card whose page read knows the copy on the work in this state. */
const withCopy = (copySummary: CopySummary): PracticeFeedbackCardEntry => ({
	...card,
	state: "open",
	copySummary,
});
/** One clean piece of work, reviewed on the day given, in the reader's own time zone. */
const clean = (number: number, day: string) => ({
	ref: pullRequest(number),
	date: inStoryYear(`${day}T00:00`),
});
const twoClean = [clean(21, "09-10"), clean(22, "09-11")];
const threeClean = [clean(20, "09-10"), clean(21, "09-11"), clean(22, "09-12")];

/** The outcomes the timeline draws, in its order, read off the markers on its line. */
const outcomesOnTheLine = (list: HTMLElement) =>
	[...list.querySelectorAll<SVGElement>("svg[data-outcome]")].map(
		(marker) => marker.dataset.outcome,
	);

/** The work the timeline links, in its order, without the new-tab note. */
const linkedWork = (list: HTMLElement) =>
	within(list)
		.getAllByRole("link")
		.map((link) => link.textContent.replace(" (opens in a new tab)", ""));

const meta = preview.meta({
	component: PracticeFeedbackCard,
	tags: ["autodocs"],
	args: {
		card,
		onRate: fn(),
		onSendComment: fn(),
		onSkipComment: fn(),
		onDisagree: fn(),
		onSendDisagreement: fn(),
		onResolve: fn(),
		onLearnMore: fn(),
		onOpenPractice: fn(),
		onOpenGroup: fn(),
	},
	// One piece of feedback is one object; a JSON control over it would edit nothing a reader
	// could not read off the stories below.
	argTypes: {
		card: { control: false },
	},
	decorators: [
		(Story) => (
			<div className="mx-auto max-w-4xl">
				<Story />
			</div>
		),
	],
});

/**
 * New feedback, nothing clean yet: the "New" badge in the accent and the blue wash. The top says
 * what it is about, with the whole explanation under "Why this was raised" and the practice's own
 * words as a small link. The tinted band says the next step;
 * "Work reviewed for this practice" under it holds the timeline on the left and the clean meter with the
 * reader's own answers on the right; the footer holds the ratings as quiet icon buttons. Thin
 * rules: above and below the band, and above the footer.
 */
export const New = meta.story({
	play: async ({ args, canvas }) => {
		const article = canvas.getByRole("article", { name: headlineOf(args.card) });
		await expect(canvas.getByText("New")).toBeVisible();
		// Hephaestus wrote the words, and the card says so in a sentence.
		await expect(within(article).getByText(WRITTEN_BY_HEPHAESTUS)).toBeVisible();
		await expect(canvas.queryByText("Open")).toBeNull();
		// The number rule and the two day rules of `feedback-text` and `lib/dates`: a word below ten,
		// the short day on the timeline, the full day and the minute in the footer.
		await expect(canvas.getByText("Created 9 September, 2:10 pm")).toBeVisible();
		// The head names the kind and number of the work the pattern recurs in, beside the state; a
		// hover, focus or tap names each piece, linked.
		const seenIn = canvas.getByRole("button", {
			name: `Recurring in three pull requests: ${headlineOf(args.card)}`,
		});
		await expect(seenIn).toBeVisible();
		await expect(seenIn.nextElementSibling).toHaveTextContent("New");
		await userEvent.hover(seenIn);
		const works = await screen.findByRole("dialog", { name: "Recurring in three pull requests" });
		await expect(within(works).getAllByRole("link")).toHaveLength(3);
		// A short heading, then one work per line, newest first.
		await expectSettledVisible(within(works).getByText("Recurring in these pull requests"));
		const lines = within(works).getAllByRole("listitem");
		await expect(lines).toHaveLength(3);
		const days = lines.map((line) => Date.parse(line.querySelector("time")?.dateTime ?? ""));
		await expect([...days].sort((a, b) => b - a)).toStrictEqual(days);
		await userEvent.unhover(seenIn);
		// The glyph leading the next-step band is decoration: nothing in the card is a checkbox the
		// reader could tick.
		await expect(canvas.queryByRole("checkbox")).toBeNull();
		// The explanation sits under its own heading, which names what the paragraph is.
		const why = within(article).getByRole("heading", { name: "Why this was raised", level: 4 });
		await expect(why).toBeVisible();
		// The card's three section headings read as one set: one size, weight and colour, and one
		// step above what each names.
		const sectionHeadings = [
			"Why this was raised",
			"Next step",
			"Work reviewed for this practice",
		].map((name) => within(article).getByRole("heading", { name, level: 4 }));
		const looks = sectionHeadings.map((heading) => {
			const style = getComputedStyle(heading);
			return [style.fontSize, style.fontWeight, style.color].join(" ");
		});
		await expect(new Set(looks).size).toBe(1);
		await expect(looks[0]).toMatch(/^14px 600 /u);
		const steps = sectionHeadings.map(
			(heading) => getComputedStyle(heading.parentElement ?? heading).rowGap,
		);
		await expect(new Set(steps).size).toBe(1);
		// The explanation is Markdown, which renders once its lazy renderer resolves.
		const explanation = await canvas.findByText(
			/Reviewers had to follow two intentions in one diff\.$/u,
		);
		await expect(why.compareDocumentPosition(explanation)).toBe(Node.DOCUMENT_POSITION_FOLLOWING);
		// The explanation shows whole, with no clamp and no "Show more".
		await expect(canvas.queryByRole("button", { name: /Show (?:more|less)/u })).toBeNull();
		await expect(explanation).toBeVisible();
		// The timeline is the centre: every piece in time order, each read as its number, its day
		// and what the review saw.
		const timeline = canvas.getByRole("list", { name: "Where it happened" });
		const items = within(timeline).getAllByRole("listitem");
		const pieces = [
			["#17", "28 August, needed attention, before this feedback"],
			["#20", "3 September, needed attention, before this feedback"],
			["#19", "6 September, needed attention, before this feedback"],
		] as const;
		await expect(items).toHaveLength(pieces.length);
		for (const [index, [name, description]] of pieces.entries()) {
			await expect(items[index]).toHaveAccessibleName(name);
			await expect(items[index]).toHaveAccessibleDescription(description);
		}
		// The meter's sentence is its description and its tooltip, no longer a line under the row.
		const meter = canvas.getByRole("meter", { name: "Clean work in a row" });
		await expect(meter).toHaveAccessibleDescription(
			"Resolves on its own once three pieces of work in a row come back clean",
		);
		await expect(meter).toHaveAttribute("aria-valuetext", "None clean yet · 3 in a row resolve it");
		await expect(
			canvas.queryByText("Resolves on its own once three pieces of work in a row come back clean", {
				ignore: ".sr-only, .sr-only *, [hidden], [hidden] *",
			}),
		).toBeNull();
		// The rule waits behind the (i) beside the zone's title, with the card's own number.
		await expect(
			within(article).queryByText("Resolves when three pieces of reviewed work come back clean."),
		).toBeNull();
		// The (i) is named for its card, so a page of cards has one name per button.
		const ruleTip = within(article).getByRole("button", { name: /^How this feedback resolves: /u });
		await expect(
			within(article)
				.getByRole("heading", { name: "Work reviewed for this practice" })
				.compareDocumentPosition(ruleTip),
		).toBe(Node.DOCUMENT_POSITION_FOLLOWING);
		await userEvent.click(ruleTip);
		const rulePanel = await screen.findByRole("dialog", { name: "How this feedback resolves" });
		await expectSettledVisible(rulePanel);
		await expect(rulePanel).toHaveTextContent(
			"Resolves when three pieces of reviewed work come back clean.",
		);
		await userEvent.keyboard("{Escape}");
		await waitFor(async () => {
			await expect(
				screen.queryByRole("dialog", { name: "How this feedback resolves" }),
			).not.toBeInTheDocument();
		});
		// A keyboard reaches the meter, and focusing it opens the sentence as its tooltip.
		await userEvent.keyboard("{Shift}");
		meter.focus();
		const tooltip = await screen.findByText(/Resolves on its own once three pieces/u, {
			selector: "[data-slot=tooltip-content], [data-slot=tooltip-content] *",
		});
		await waitFor(async () =>
			expect(tooltip.closest("[data-slot=tooltip-content]")).toHaveAttribute("data-open"),
		);
		meter.blur();
		// Three hollow dots wait for the clean work, and only the last says "resolves".
		await expect(canvas.getAllByText("resolves")).toHaveLength(1);
		await expect(canvas.queryByText("next")).toBeNull();
		// The band has a rule below it as well as above, so it does not run into the progress.
		const band = within(article)
			.getByRole("heading", { name: "Next step" })
			.closest<HTMLElement>("[data-next-step]");
		if (!band) {
			throw new Error("Expected the next step's band.");
		}
		await expect(band).toHaveAttribute("data-next-step", "open");
		await expect(getComputedStyle(band).backgroundColor).toBe(themeColor(band, "highlight-wash"));
		await expect(getComputedStyle(band).borderTopWidth).toBe("1px");
		await expect(getComputedStyle(band).borderBottomWidth).toBe("1px");
		// The call to action: a narrow accent strip on the left edge, as tall as the band, rather than a
		// border, so there is no mitred corner where it meets the rules.
		await expect(getComputedStyle(band).borderLeftWidth).toBe("0px");
		const edge = band.querySelector("[data-next-step-edge]");
		if (!edge) {
			throw new Error("Expected the next step's accent edge.");
		}
		await expect(edge.getBoundingClientRect().width).toBeGreaterThan(0);
		await expect(edge.getBoundingClientRect().width).toBeLessThan(band.clientWidth / 50);
		await expect(edge.getBoundingClientRect().height).toBe(band.clientHeight);
		// The order: what it is about, the next step, then the progress with the answers in it.
		const inOrder = [
			within(article).getByRole("heading", { name: headlineOf(args.card) }),
			within(article).getByRole("heading", { name: "Next step" }),
			within(article).getByRole("heading", { name: "Work reviewed for this practice" }),
			timeline,
			within(article).getByRole("group", { name: "Or mark it yourself" }),
			within(article).getByRole("group", { name: "Rate this feedback" }),
		];
		for (const [index, element] of inOrder.slice(1).entries()) {
			await expect(inOrder[index]?.compareDocumentPosition(element) ?? 0).toBe(
				Node.DOCUMENT_POSITION_FOLLOWING,
			);
		}
		// The reader's own answers write the registry's values.
		const response = within(canvas.getByRole("group", { name: "Or mark it yourself" }));
		await userEvent.click(response.getByRole("button", { name: "I fixed this" }));
		await expect(args.onResolve).toHaveBeenCalledWith("ADDRESSED");
		// The head names the practice as a control that opens it, large enough to press.
		const pill = canvas.getByRole("button", { name: "Scope the change to one concern" });
		await expectTouchTarget(pill);
		await userEvent.click(pill);
		await expect(args.onOpenPractice).toHaveBeenCalledWith("scope-one-reviewable-change");
		// The group's icon stands beside the group's name, not inside the practice pill.
		const groupName = canvas.getByRole("button", { name: "Packaging work for review" });
		await expect(groupName.parentElement?.querySelector("svg")).not.toBeNull();
		await expect(pill.querySelector("svg")).toBeNull();
		await userEvent.click(groupName);
		await expect(args.onOpenGroup).toHaveBeenCalledWith("review-ready-work");
		// "Learn more about this practice" is a link-styled button.
		await userEvent.click(canvas.getByRole("button", { name: "Learn more about this practice" }));
		await expect(args.onLearnMore).toHaveBeenCalledOnce();
	},
});

/**
 * The body is the composer's own Markdown: a lead-in, then one bullet per piece of work with its
 * name in bold and the value it turns on in code. Every reference to a piece of work the card
 * carries is still that piece's link, wherever the Markdown puts it.
 */
export const MarkdownBody = meta.story({
	args: {
		card: {
			...card,
			state: "open",
			practiceSlug: "state-the-value-under-test",
			practiceName: "State the value the change exists to set",
			headline: "The thing a change exists to set is the thing no test states",
			body: [
				"Three changes here set a value that no test says out loud.",
				"",
				"- **Page size (#17)** — the paging test asserts the response is not empty, never that it holds `20` items.",
				"- **Retry ceiling (#19)** — the retry test waits for success and never states the ceiling of *three* attempts.",
				"- **Timeout (#20)** — the timeout moved to 90 seconds with nothing naming the new bound.",
			].join("\n"),
			nextStep:
				"When a change picks a number, write the test that fails if the number changes back.",
		},
	},
	play: async ({ canvas }) => {
		// The body's own list, not the timeline's, which is named.
		const bullets = canvas.getAllByRole("list").find((list) => !list.hasAttribute("aria-label"));
		if (!bullets) {
			throw new Error("Expected the body's bullet list");
		}
		const [pageSize, retries, ...rest] = within(bullets).getAllByRole("listitem");
		if (!pageSize || !retries) {
			throw new Error("One bullet per change the body names");
		}
		await expect(rest).toHaveLength(1);
		// The lead-in is a bold run inside the item, and the raw Markdown is nowhere on screen.
		await expect(pageSize.querySelector("strong")).toHaveTextContent(/^Page size \(#17/u);
		await expect(canvas.queryByText(/\*\*/u)).toBeNull();
		// A backticked value is code, and the reference beside it is still the work's own link.
		await expect(within(pageSize).getByText("20", { selector: "code" })).toBeVisible();
		await expect(within(pageSize).getByRole("link", { name: /^#17/u })).toHaveAttribute(
			"target",
			"_blank",
		);
		await expect(retries.querySelector("em")).toHaveTextContent("three");
	},
});

export const NewInDarkMode = meta.story({
	globals: { theme: "dark" },
	play: async ({ canvas }) => {
		const heading = canvas.getByRole("heading", { name: "Next step" });
		const band = heading.closest("[data-next-step]") ?? heading;
		await expect(band).toHaveAttribute("data-next-step", "open");
		await expect(getComputedStyle(band).backgroundColor).toBe(themeColor(band, "highlight-wash"));
	},
});

/** The next step is Markdown too: a test or a command the composer names is code. */
export const MarkdownNextStep = meta.story({
	args: {
		card: {
			...card,
			state: "open",
			nextStep: "Add a test to `PagingControllerTest` that fails when the page size is not `20`.",
		},
	},
	play: async ({ canvas }) => {
		const code = canvas.getByText("PagingControllerTest", { selector: "code" });
		await expect(code).toBeVisible();
		// The typography plugin draws a backtick on each side of inline code unless told not to.
		await expect(getComputedStyle(code, "::before").content).toBe("none");
	},
});

/**
 * Two of three clean: the "Open" badge, and the clean pieces join the timeline after the mark
 * "Feedback created", joined in green, and one hollow place waits at the end for the piece that
 * resolves it. The timeline spans its width, every piece evenly spaced along one thin line, each
 * its outcome's registry icon: a wrench where it needed attention, a check in a circle where it
 * came back clean.
 */
export const TwoOfThreeClean = meta.story({
	args: { card: { ...card, state: "open", cleanWork: twoClean } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("New")).toBeNull();
		await expect(canvas.getByText("Open")).toBeVisible();
		const meter = canvas.getByRole("meter", { name: "Clean work in a row" });
		await expect(meter).toHaveAttribute("aria-valuenow", "2");
		await expect(meter).toHaveAttribute("aria-valuemax", "3");
		await expect(
			meter.querySelectorAll('[data-slot="meter-track"] > [data-slot="meter-segment"]'),
		).toHaveLength(3);
		await expect(meter.querySelectorAll('[data-slot="meter-segment"][data-filled]')).toHaveLength(
			2,
		);
		await expect(meter.querySelector('[data-slot="meter-indicator"]')).toBeNull();
		await expect(meter).toHaveAttribute("aria-valuetext", "2 clean in a row · 1 more resolves it");
		const timeline = within(canvas.getByRole("list", { name: "Where it happened" }));
		await expect(
			timeline
				.getAllByRole("link")
				.map((link) => link.textContent.replace(" (opens in a new tab)", "")),
		).toStrictEqual(["#17", "#20", "#19", "#21", "#22"]);
		await expect(timeline.getAllByRole("listitem").at(-1)).toHaveTextContent(
			/#22.*11 September, clean$/u,
		);
		// The missing place is drawn, not read: the meter already says it.
		await expect(canvas.getByText("resolves")).toBeVisible();
		await expect(timeline.getAllByRole("listitem")).toHaveLength(5);
		// The line spans the width it has, and its six places share it evenly. The mark for the
		// feedback stands between the evidence and the clean work, in only the room its caption needs.
		const list = canvas.getByRole("list", { name: "Where it happened" });
		const box = list.parentElement;
		if (!box) {
			throw new Error("Expected the timeline's box.");
		}
		await expect(list.getBoundingClientRect().width).toBeGreaterThanOrEqual(box.clientWidth - 8);
		const places = [...list.querySelectorAll<HTMLElement>(":scope > *")];
		await expect(places.findIndex((place) => Object.hasOwn(place.dataset, "feedbackCreated"))).toBe(
			3,
		);
		await expect(canvas.getByText("Feedback created")).toBeVisible();
		const widths = places
			.filter((place) => !Object.hasOwn(place.dataset, "feedbackCreated"))
			.map((place) => place.getBoundingClientRect().width);
		await expect(widths).toHaveLength(6);
		await expect(Math.max(...widths) - Math.min(...widths)).toBeLessThan(1);
		// Each piece is its outcome's icon on the line: a check in a circle for clean, a wrench for
		// needed attention.
		const markers = [...list.querySelectorAll<SVGElement>("svg[data-outcome]")];
		await expect(markers.map((marker) => marker.dataset.outcome)).toStrictEqual([
			"NOT_MET",
			"NOT_MET",
			"NOT_MET",
			"MET",
			"MET",
		]);
		await expect(markers.map((marker) => marker.classList.contains("lucide-wrench"))).toStrictEqual(
			[true, true, true, false, false],
		);
		await expect(
			markers.map((marker) => marker.classList.contains("lucide-circle-check")),
		).toStrictEqual([false, false, false, true, true]);
		// The registry's icons in its tones, the same the profile and the admin pages draw, with no
		// ground behind them.
		await expect(
			markers.map((marker) => marker.classList.contains("text-destructive")),
		).toStrictEqual([true, true, true, false, false]);
		await expect(markers.map((marker) => marker.classList.contains("text-success"))).toStrictEqual([
			false,
			false,
			false,
			true,
			true,
		]);
		for (const marker of markers) {
			await expect(marker.closest(".rounded-full")).toBeNull();
		}
		// The card's own edge is the one strong line, with a faint shadow; the rules inside are lighter.
		const article = canvas.getByRole("article");
		const edge = getComputedStyle(article);
		await expect(edge.boxShadow).not.toBe("none");
		const footer = canvas.getByRole("group", { name: "Rate this feedback" }).parentElement;
		if (!footer) {
			throw new Error("Expected the card's footer.");
		}
		await expect(getComputedStyle(footer).borderTopColor).not.toBe(edge.borderTopColor);
	},
});

/** Nine pieces of work: seven that needed attention in August, then two clean in September. */
const longHistory = [11, 12, 13, 14, 15, 16, 17].map((number, index) => ({
	ref: pullRequest(number),
	date: inStoryYear(`08-${String(10 + index * 3).padStart(2, "0")}T00:00`),
	outcome: "NOT_MET" as const,
}));

/**
 * A long history: nine pieces of reviewed work, and the timeline shows the five newest, never
 * more. The four older ones fold into one short "…" stretch at the start of the line, with no count, and
 * the one clean piece still needed waits as a hollow dot after the newest.
 */
export const LongHistory = meta.story({
	args: {
		card: { ...card, state: "open", reviewedWork: longHistory, cleanWork: twoClean },
	},
	play: async ({ canvas }) => {
		const list = canvas.getByRole("list", { name: "Where it happened" });
		const timeline = within(list);
		// Five pieces, the newest, oldest first.
		await expect(
			timeline
				.getAllByRole("link")
				.map((link) => link.textContent.replace(" (opens in a new tab)", "")),
		).toStrictEqual(["#15", "#16", "#17", "#21", "#22"]);
		await expect(list.querySelectorAll("svg[data-outcome]")).toHaveLength(5);
		// The older four are one place at the start, not a dot each.
		const items = timeline.getAllByRole("listitem");
		await expect(items).toHaveLength(6);
		await expect(items[0]).toHaveTextContent("Earlier work not shown");
		await expect(items[0]).toHaveAttribute("data-earlier-work");
		await expect(canvas.queryByText(/four earlier|4 earlier/u)).toBeNull();
		// One clean piece still needed: one hollow dot, the one that resolves.
		await expect(canvas.getAllByText("resolves")).toHaveLength(1);
		await expect(canvas.getByRole("meter", { name: "Clean work in a row" })).toHaveAttribute(
			"aria-valuetext",
			"2 clean in a row · 1 more resolves it",
		);
	},
});

/**
 * "Work reviewed for this practice" on a card of its full width: the left side is the timeline, the
 * right side one compact block, well apart from it. In the block the meter's muted line stands above
 * its track, the label "Or mark it yourself" follows, then the two answers in a row of one height; the
 * block's left edges align, and the block stands at the zone's right edge. A card narrower than
 * 36rem stacks the block under the timeline, as `Mobile` shows.
 */
export const ProgressSides = meta.story({
	args: { card: { ...card, state: "open", cleanWork: twoClean } },
	play: async ({ canvas, canvasElement }) => {
		const box = canvas.getByRole("list", { name: "Where it happened" }).parentElement;
		const block = canvasElement.querySelector("[data-progress-status]");
		if (!box || !block) {
			throw new Error("Expected the timeline's box and the status block.");
		}
		const line = box.getBoundingClientRect();
		const side = block.getBoundingClientRect();
		const meterElement = canvas.getByRole("meter", { name: "Clean work in a row" });
		const meter = meterElement.getBoundingClientRect();
		const label = canvas.getByText("Or mark it yourself").getBoundingClientRect();
		const answers = canvas.getByRole("group", { name: "Or mark it yourself" });
		const buttons = within(answers)
			.getAllByRole("button")
			.map((button) => button.getBoundingClientRect());
		// The block stands right of the timeline with room between, at the zone's right edge.
		await expect(side.left - line.right).toBeGreaterThanOrEqual(32);
		const zone = block.parentElement?.getBoundingClientRect();
		await expect(Math.abs((zone?.right ?? 0) - side.right)).toBeLessThan(1);
		// Meter, label, answers: under each other, their left edges on one line.
		await expect(label.top).toBeGreaterThanOrEqual(meter.bottom);
		await expect(answers.getBoundingClientRect().top).toBeGreaterThanOrEqual(label.bottom);
		for (const left of [label.left, buttons[0]?.left ?? 0]) {
			await expect(Math.abs(left - meter.left)).toBeLessThan(1);
		}
		// The count is one muted line above the track, set like "Or mark it yourself".
		const value = within(meterElement).getByText("2 clean in a row · 1 more resolves it");
		await expect(Math.abs(value.getBoundingClientRect().left - meter.left)).toBeLessThan(1);
		const answersLabel = canvas.getByText("Or mark it yourself");
		await expect(getComputedStyle(value).fontSize).toBe(getComputedStyle(answersLabel).fontSize);
		await expect(getComputedStyle(value).color).toBe(getComputedStyle(answersLabel).color);
		const track = value.nextElementSibling?.getBoundingClientRect();
		await expect(track?.width ?? 0).toBeGreaterThanOrEqual(96);
		await expect(track?.top ?? 0).toBeGreaterThanOrEqual(value.getBoundingClientRect().bottom);
		// The two answers in one row, of one height.
		await expect(buttons).toHaveLength(2);
		await expect(Math.abs((buttons[0]?.top ?? 0) - (buttons[1]?.top ?? 1))).toBeLessThan(1);
		await expect(buttons[0]?.height).toBe(buttons[1]?.height);
		// The line still opens at its start, as it fits its side without scrolling.
		await expect(box.scrollWidth).toBe(box.clientWidth);
	},
});

/**
 * The work resolved it: the card wears the success colour's wash, the badge, the green tick leading
 * the band and the filled meter carry the state, the closing sentence stands under "Your last
 * reviewed work", and the footer dates the resolution.
 */
export const Resolved = meta.story({
	args: {
		card: {
			...card,
			state: "resolved",
			cleanWork: threeClean,
			condition: [
				text("Resolved by the work on 9 September · "),
				work(pullRequest(20)),
				text(", "),
				work(pullRequest(21)),
				text(" and "),
				work(pullRequest(22)),
				text(" came back clean"),
			],
		},
		usefulness: "HELPFUL",
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Resolved")).toBeVisible();
		const heading = canvas.getByRole("heading", { name: "Next step" });
		const band = heading.closest("[data-next-step]") ?? heading;
		await expect(band).toHaveAttribute("data-next-step", "resolved");
		await expect(getComputedStyle(band).backgroundColor).toBe(themeColor(band, "success-wash"));
		await expect(canvas.queryByText("Open")).toBeNull();
		await expect(canvas.getByText("3 clean in a row")).toBeVisible();
		await expect(canvas.getByText("Resolved 9 September")).toBeVisible();
		// Each reference carries its own "(opens in a new tab)", so the words are matched around
		// them.
		await expect(canvas.getByText(/came back clean$/u)).toHaveTextContent(
			/^Resolved by the work on 9 September · #20.*, #21.* and #22.* came back clean$/u,
		);
		await expect(canvas.getByRole("button", { name: "Helpful" })).toHaveAttribute(
			"aria-pressed",
			"true",
		);
		// The closing sentence stands under the zone's title, in place of the rule.
		await expect(canvas.queryByText(/^Resolves when/u)).toBeNull();
		// The work's resolution is not the reader's to take back, so there is no answer to give.
		await expect(canvas.queryByRole("group", { name: "Or mark it yourself" })).toBeNull();
	},
});

export const ResolvedInDarkMode = meta.story({ ...Resolved.input, globals: { theme: "dark" } });

/**
 * The reader's answer is a claim the next work confirms, not a resolution, so the card closes
 * without the success wash. "I fixed this" stays pressed, and its tooltip says a second press
 * takes it back.
 */
export const MarkedByYou = meta.story({
	args: {
		card: {
			...card,
			state: "marked",
			cleanWork: twoClean,
			condition: [text("Marked as addressed on 9 September. Your next work confirms it.")],
			timestamp: inStoryYear("09-09T16:05"),
		},
		resolution: "ADDRESSED",
	},
	play: async ({ args, canvas, canvasElement }) => {
		await expect(canvas.getByText("Marked by you")).toBeVisible();
		await expect(canvas.queryByText("Resolved")).toBeNull();
		await expect(canvas.getByText("Marked 9 September")).toBeVisible();
		await expect(
			canvas.getByText("Marked as addressed on 9 September. Your next work confirms it."),
		).toBeVisible();
		await expect(canvas.getByText("2 clean in a row · 1 more resolves it")).toBeVisible();
		// The reader can no longer act on it, so the next step leaves the accent: no accent edge, and
		// the neutral ground.
		const band = canvas.getByRole("heading", { name: "Next step" }).closest("[data-next-step]");
		await expect(band?.querySelector("[data-next-step-edge]")).toBeNull();
		const neutral = document.createElement("span");
		neutral.className = "bg-sidebar";
		canvasElement.append(neutral);
		await expect(getComputedStyle(band ?? canvasElement).backgroundColor).toBe(
			getComputedStyle(neutral).backgroundColor,
		);
		neutral.remove();
		const fixed = canvas.getByRole("button", { name: "I fixed this" });
		await expect(fixed).toHaveAttribute("aria-pressed", "true");
		await expect(fixed).toHaveAccessibleDescription(/Press it again to take it back\.$/u);
		await userEvent.hover(fixed);
		const takeBack = await screen.findByText(/Press it again to take it back\.$/u, {
			selector: "[data-slot=tooltip-content]",
			// The tooltip waits in the page with `hidden` until it opens.
			ignore: "script, style",
		});
		await waitFor(async () => expect(takeBack).toHaveAttribute("data-open"), { timeout: 2000 });
		await userEvent.unhover(fixed);
		await expect(canvas.getByRole("button", { name: "Does not fit my work" })).toHaveAttribute(
			"aria-pressed",
			"false",
		);
		await userEvent.click(fixed);
		await expect(args.onResolve).toHaveBeenCalledWith("ADDRESSED");
	},
});

/**
 * The two answers in the student's words under the label "Or mark it yourself". What each does is
 * no visible line: its tooltip says it, and a screen reader hears it as the button's description.
 * They write the registry's values, `ADDRESSED` and `NOT_APPLICABLE`.
 */
export const ResponseLabels = meta.story({
	args: { card: { ...card, state: "open" } },
	play: async ({ args, canvas }) => {
		const answers = within(canvas.getByRole("group", { name: "Or mark it yourself" }));
		const fixed = answers.getByRole("button", { name: "I fixed this" });
		const doesNotFit = answers.getByRole("button", { name: "Does not fit my work" });
		await expect(fixed).toHaveAccessibleDescription(
			"The card moves to Marked by you, and your next work confirms it.",
		);
		await expect(doesNotFit).toHaveAccessibleDescription(
			"The card moves to Marked by you, and a later review of the same work does not send you this point again here or in a conversation.",
		);
		// No visible explanation: the effect waits in each button's tooltip.
		await expect(
			canvas.queryByText(/a later review of the same work does not send you/u, {
				ignore: ".sr-only, [hidden], [hidden] *",
			}),
		).toBeNull();
		await userEvent.hover(doesNotFit);
		const tooltip = await screen.findByText(/a later review of the same work does not send you/u, {
			selector: "[data-slot=tooltip-content]",
			// The tooltip waits in the page with `hidden` until it opens.
			ignore: "script, style",
		});
		await waitFor(async () => expect(tooltip).toHaveAttribute("data-open"), { timeout: 2000 });
		await userEvent.unhover(doesNotFit);
		await userEvent.click(fixed);
		await expect(args.onResolve).toHaveBeenLastCalledWith("ADDRESSED");
		await userEvent.click(doesNotFit);
		await expect(args.onResolve).toHaveBeenLastCalledWith("NOT_APPLICABLE");
	},
});

export const Ratings = meta.story({
	args: { card: { ...card, state: "open" }, usefulness: "HELPFUL" },
	play: async ({ args, canvas }) => {
		const ratings = within(canvas.getByRole("group", { name: "Rate this feedback" }));
		const helpful = ratings.getByRole("button", { name: "Helpful" });
		await expect(helpful).toHaveAttribute("aria-pressed", "true");
		await expectTouchTarget(helpful);
		// Quieter than the action: no ground at rest.
		const notHelpful = ratings.getByRole("button", { name: "Not helpful" });
		await expect(getComputedStyle(notHelpful).backgroundColor).toBe("rgba(0, 0, 0, 0)");
		await userEvent.click(notHelpful);
		await expect(args.onRate).toHaveBeenCalledWith("UNHELPFUL");
		await userEvent.click(helpful);
		await expect(args.onRate).toHaveBeenLastCalledWith("HELPFUL");
		await userEvent.click(ratings.getByRole("button", { name: "Disagree" }));
		await expect(args.onDisagree).toHaveBeenCalledOnce();
		// The tooltip says what a rating means. A press closes a tooltip until the pointer comes back.
		await userEvent.unhover(notHelpful);
		await userEvent.hover(notHelpful);
		const tooltip = await screen.findByText(/This did not tell you anything you could act on/u, {
			selector: "[data-slot=tooltip-content]",
			// The tooltip waits in the page with `hidden` until it opens.
			ignore: "script, style",
		});
		await waitFor(async () => expect(tooltip).toHaveAttribute("data-open"), { timeout: 2000 });
	},
});

/** The disagreement band asks for an optional note that only the reader reads, so Send works with none. */
export const DisagreeOpen = meta.story({
	args: { card: { ...card, state: "open" }, openBand: "disagreement" },
	play: async ({ args, canvas }) => {
		const field = canvas.getByRole("textbox", { name: "What is wrong in this feedback?" });
		await expect(field).not.toBeRequired();
		await expect(field).not.toHaveAccessibleDescription(/admin/u);
		await userEvent.type(field, "#17 split the refactor out already.");
		await userEvent.click(canvas.getByRole("button", { name: "Send" }));
		await expect(args.onSendDisagreement).toHaveBeenCalledWith(
			"#17 split the refactor out already.",
		);
	},
});

export const Disagreed = meta.story({
	args: { card: { ...card, state: "open" }, resolution: "DISAGREE" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Disagree" })).toHaveAttribute(
			"aria-pressed",
			"true",
		);
		await expect(canvas.getByText("Open")).toBeVisible();
	},
});

/** "Helpful" opens the note band: an optional line, sent or skipped. */
export const HelpfulNoteOpen = meta.story({
	args: { card: { ...card, state: "open" }, usefulness: "HELPFUL", openBand: "comment" },
	play: async ({ args, canvas }) => {
		const field = canvas.getByRole("textbox", { name: "What worked about this feedback?" });
		await expect(field).toBeVisible();
		await expect(field).not.toBeRequired();
		await userEvent.type(field, "The split into two merge requests was the right call.");
		await userEvent.click(canvas.getByRole("button", { name: "Send" }));
		await expect(args.onSendComment).toHaveBeenCalledWith(
			"The split into two merge requests was the right call.",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Skip" }));
		await expect(args.onSkipComment).toHaveBeenCalledOnce();
	},
});

export const NotHelpfulNoteOpen = meta.story({
	args: { card: { ...card, state: "open" }, usefulness: "UNHELPFUL", openBand: "comment" },
	play: async ({ args, canvas }) => {
		const field = canvas.getByRole("textbox", { name: "Why was this not helpful?" });
		await expect(field).not.toBeRequired();
		await userEvent.type(field, "Each of these was already one concern.");
		await userEvent.click(canvas.getByRole("button", { name: "Send" }));
		await expect(args.onSendComment).toHaveBeenCalledWith("Each of these was already one concern.");
	},
});

/** Whether a press at the middle of `element` lands on it, rather than on a layer over it. */
function takesItsOwnPress(element: HTMLElement): boolean {
	const box = element.getBoundingClientRect();
	const hit = document.elementFromPoint(box.left + box.width / 2, box.top + box.height / 2);
	return hit !== null && element.contains(hit);
}

/**
 * The card as one target: a press anywhere on it opens the practice through "Learn more
 * about this practice", which stretches over the card. Every control inside still takes its own
 * press, and none of them opens the practice.
 */
export const CardLink = meta.story({
	args: { card: { ...card, state: "open", cleanWork: twoClean } },
	play: async ({ args, canvas }) => {
		const article = canvas.getByRole("article", { name: headlineOf(args.card) });
		// A press on the text lands on the card's link, which opens the practice.
		const heading = within(article).getByRole("heading", { name: headlineOf(args.card) });
		const box = heading.getBoundingClientRect();
		const hit = document.elementFromPoint(box.left + 8, box.top + box.height / 2);
		if (!(hit instanceof HTMLElement)) {
			throw new Error("Expected an element over the heading.");
		}
		await expect(hit).toHaveAccessibleName("Learn more about this practice");
		await userEvent.click(hit);
		await expect(args.onLearnMore).toHaveBeenCalledOnce();
		// The inner controls lie above the card's link.
		const controls = [
			canvas.getByRole("button", { name: "Scope the change to one concern" }),
			canvas.getByRole("button", { name: "Packaging work for review" }),
			canvas.getByRole("button", { name: "Helpful" }),
			canvas.getByRole("button", { name: "Disagree" }),
			...within(canvas.getByRole("list", { name: "Where it happened" })).getAllByRole("link"),
			...within(canvas.getByRole("group", { name: "Or mark it yourself" })).getAllByRole("button"),
		];
		for (const control of controls) {
			await expect(takesItsOwnPress(control)).toBe(true);
		}
		await userEvent.click(canvas.getByRole("button", { name: "Helpful" }));
		await expect(args.onRate).toHaveBeenCalledWith("HELPFUL");
		await userEvent.click(canvas.getByRole("button", { name: "Disagree" }));
		await expect(args.onDisagree).toHaveBeenCalledOnce();
		await userEvent.click(canvas.getByRole("button", { name: "Scope the change to one concern" }));
		await expect(args.onOpenPractice).toHaveBeenCalledWith("scope-one-reviewable-change");
		await expect(args.onLearnMore).toHaveBeenCalledOnce();
	},
});

/**
 * The hover state: the card takes a light tint and "Learn more about this practice" turns to the
 * accent, underlined as the app's links are, with its arrow. Hover the card in the canvas to see it.
 */
export const Hover = meta.story({
	args: { card: { ...card, state: "open", cleanWork: twoClean } },
	play: async ({ canvas }) => {
		// The link is there at rest too, never shown on hover alone, and not underlined until the card
		// is hovered: then it takes the app's link underline, as the work links do.
		const learnMore = canvas.getByRole("button", { name: "Learn more about this practice" });
		await expect(learnMore).toBeVisible();
		await expect(getComputedStyle(learnMore).textDecorationLine).toBe("none");
		await expect(learnMore).toHaveClass("group-hover/card:underline");
		const workLink = canvas.getAllByRole("link", { name: /^#19/u })[0];
		if (!workLink) {
			throw new Error("Expected #19 in the explanation.");
		}
		for (const property of ["textUnderlineOffset", "textDecorationThickness"] as const) {
			await expect(getComputedStyle(learnMore)[property]).toBe(
				getComputedStyle(workLink)[property],
			);
		}
		await expect(learnMore).toHaveAttribute("data-card-link");
	},
});

/**
 * The keyboard: the card's link is one tab stop, and focusing it shows the card the way a
 * hover does, with the focus ring around the whole card and the link underlined. Enter opens the
 * practice.
 */
export const KeyboardFocus = meta.story({
	args: { card: { ...card, state: "open" } },
	play: async ({ args, canvas }) => {
		const article = canvas.getByRole("article", { name: headlineOf(args.card) });
		const link = canvas.getByRole("button", { name: "Learn more about this practice" });
		// Tab from the last control before it in the reading order: the explanation's work links.
		const before = within(article).getAllByRole("link", { name: /^#20/u })[0];
		if (!before) {
			throw new Error("Expected #20 in the explanation.");
		}
		before.focus();
		await userEvent.tab();
		await expect(link).toHaveFocus();
		// Focused, the link is underlined as the app's links are.
		await expect(getComputedStyle(link).textDecorationLine).toBe("underline");
		// The card shows the hover's tint and its own focus ring.
		await expect(link).toHaveAttribute("data-card-link");
		await expect(getComputedStyle(article).boxShadow).not.toBe("none");
		await userEvent.keyboard("{Enter}");
		await expect(args.onLearnMore).toHaveBeenCalledOnce();
	},
});

/**
 * Clean and needed-attention work mixed on one line, in time order whatever order it was given in.
 * The icon tells them apart on screen, and each place also says it in words for a screen reader.
 * All four pieces came before the feedback, so the mark "Feedback created" closes the evidence and
 * the two clean pieces are muted: they do not count, and the meter reads "None clean yet".
 */
export const EveryOutcome = meta.story({
	args: {
		card: {
			...card,
			state: "open",
			practiceSlug: "describe-what-and-why",
			practiceName: "Describe what changed and why",
			headline: "Descriptions named the what, rarely the why",
			body: "#16 and #19 listed the files touched but not the problem behind them; the reviewer on #19 asked in the first comment what the change was for.",
			reviewedWork: [
				{ ref: pullRequest(16), date: inStoryYear("08-24T00:00"), outcome: "NOT_MET" },
				{ ref: pullRequest(19), date: inStoryYear("09-06T00:00"), outcome: "NOT_MET" },
				{ ref: pullRequest(20), date: inStoryYear("09-03T00:00"), outcome: "MET" },
				{
					ref: pullRequest(21),
					date: inStoryYear("09-08T00:00"),
					outcome: "MET",
				},
			],
			nextStep:
				"Before the file list, write one paragraph on the problem and the decision you took.",
		},
	},
	play: async ({ canvas }) => {
		// Oldest first whatever order the work was given in: #16 on 24 Aug, #20 on 3 Sept, #19 on
		// 6 Sept, #21 on 8 Sept.
		const list = canvas.getByRole("list", { name: "Where it happened" });
		await expect(linkedWork(list)).toStrictEqual(["#16", "#20", "#19", "#21"]);
		await expect(outcomesOnTheLine(list)).toStrictEqual(["NOT_MET", "MET", "NOT_MET", "MET"]);
		await expect(within(list).getAllByRole("listitem")[1]).toHaveTextContent(
			/, clean, before this feedback$/u,
		);
		await expect(within(list).getAllByRole("listitem")[2]).toHaveTextContent(
			/, needed attention, before this feedback$/u,
		);
		// Clean work before the feedback is muted, not the green of the work that counts.
		const markers = [...list.querySelectorAll<SVGElement>("svg[data-outcome]")];
		await expect(markers.map((marker) => marker.classList.contains("text-success"))).toStrictEqual([
			false,
			false,
			false,
			false,
		]);
		await expect(
			markers.map((marker) => marker.classList.contains("text-muted-foreground")),
		).toStrictEqual([false, true, false, true]);
		// The mark for the feedback follows the evidence, and the places still missing follow it.
		const places = [...list.querySelectorAll<HTMLElement>(":scope > *")];
		await expect(places.findIndex((place) => Object.hasOwn(place.dataset, "feedbackCreated"))).toBe(
			4,
		);
		await expect(canvas.getByRole("meter", { name: "Clean work in a row" })).toHaveAttribute(
			"aria-valuetext",
			"None clean yet · 3 in a row resolve it",
		);
	},
});

/** Work at GitLab: the timeline and the explanation read the wire's own labels, with their sigil. */
export const GitLabWork = meta.story({
	args: {
		card: {
			...card,
			state: "open",
			reviewedWork: card.reviewedWork.map((piece) => ({
				...piece,
				ref: { ...piece.ref, provider: "GITLAB", label: piece.ref.label.replace("#", "!") },
			})),
		},
	},
	play: async ({ canvas }) => {
		const list = canvas.getByRole("list", { name: "Where it happened" });
		await expect(linkedWork(list)).toStrictEqual(["!17", "!20", "!19"]);
		// The head follows the provider: merge requests at GitLab.
		await expect(canvas.getByText("Recurring in three merge requests")).toBeVisible();
	},
});

/**
 * Work of more than one kind — a pull request and an issue, with clean work in a conversation —
 * stands on one line in time order; the conversation has no page, so it is named, not linked.
 */
export const MixedWork = meta.story({
	args: {
		card: {
			...card,
			state: "open",
			reviewedWork: [
				{ ref: pullRequest(17), date: inStoryYear("08-28T00:00"), outcome: "NOT_MET" },
				{ ref: issue(13), date: inStoryYear("09-03T00:00"), outcome: "NOT_MET" },
			],
			cleanWork: [{ ref: conversation("#releases"), date: inStoryYear("09-10T00:00") }],
		},
	},
	play: async ({ canvas }) => {
		const list = canvas.getByRole("list", { name: "Where it happened" });
		await expect(within(list).getAllByRole("listitem")).toHaveLength(3);
		await expect(linkedWork(list)).toStrictEqual(["#17", "#13"]);
		await expect(within(list).getByText("#releases")).toBeVisible();
		// Two kinds of work: the head names neither, and counts only the work the feedback rests on.
		await expect(canvas.getByText("Recurring in two pieces of reviewed work")).toBeVisible();
	},
});

export const InterleavedReviewTimes = meta.story({
	args: {
		card: { ...card, preparedAt: inStoryYear("09-02T00:00"), cleanWork: [clean(21, "09-04")] },
	},
	play: async ({ canvas }) => {
		const list = canvas.getByRole("list", { name: "Where it happened" });
		await expect(linkedWork(list)).toStrictEqual(["#17", "#20", "#21", "#19"]);
		await expect(within(list).getByText("Feedback created")).toBeVisible();
		await expect(within(list).getAllByRole("listitem")[3]).not.toHaveTextContent(
			"before this feedback",
		);
		await expect([...list.querySelectorAll("[data-before-feedback]")]).toHaveLength(1);
	},
});

export const OnlyReviewsAfterCreation = meta.story({
	args: { card: { ...card, preparedAt: inStoryYear("08-01T00:00") } },
	play: async ({ canvas }) => {
		const list = canvas.getByRole("list", { name: "Where it happened" });
		await expect(within(list).queryByText("Feedback created")).toBeNull();
		await expect([...list.querySelectorAll("[data-before-feedback]")]).toHaveLength(0);
		await expect(list).not.toHaveTextContent("before this feedback");
	},
});

/**
 * A practice in no group: the head says the feedback is unassigned and leaves it at that, since
 * there is no group level to open. The pill and the name wear the neutral grey any group without a
 * colour falls back to.
 */
export const WithoutGroup = meta.story({
	args: { card: { ...card, state: "open", group: undefined } },
	play: async ({ args, canvas }) => {
		await expect(canvas.getByText("Unassigned")).toBeVisible();
		// A word, not a control: nothing to press and nowhere to go.
		await expect(canvas.queryByRole("button", { name: "Unassigned" })).toBeNull();
		await expect(canvas.queryByRole("link", { name: "Unassigned" })).toBeNull();
		await expect(args.onOpenGroup).not.toHaveBeenCalled();
	},
});

const workWithoutAnAddress = {
	...card,
	state: "open",
	body: "In #backend-review the outage that held the release was first mentioned the next morning.",
	reviewedWork: [
		{
			ref: conversation("#backend-review"),
			date: inStoryYear("08-12T00:00"),
			outcome: "NOT_MET",
			observationId: "backend-review-observation",
		},
	],
	cleanWork: [
		{
			ref: conversation("#releases"),
			date: inStoryYear("09-10T00:00"),
			observationId: "releases-observation",
		},
	],
} satisfies PracticeFeedbackCardEntry;

/**
 * Work the provider exposes no page for — a Slack channel — is named in the body and on the
 * timeline alike as a word: no link, and none of the link's hover either.
 */
export const WorkWithoutAnAddress = meta.story({
	args: { card: workWithoutAnAddress },
	play: async ({ canvas }) => {
		const timeline = canvas.getByRole("list", { name: "Where it happened" });
		await expect(canvas.queryByRole("link")).toBeNull();
		await expect(within(timeline).getAllByRole("listitem")).toHaveLength(2);
		// No link or button on the line, so the pieces themselves are its tab stop.
		await expect(timeline.parentElement).not.toHaveAttribute("tabindex");
		await expect(within(timeline).getAllByRole("listitem")[0]).toHaveAttribute("tabindex", "0");
		// The body names it in its own words, since only a number carries an address to link to.
		await expect(await canvas.findByText(/^In #backend-review the outage/u)).toBeVisible();
	},
});

/**
 * The line is one tab stop on a piece of work. From it Tab reaches that piece's observation button,
 * Right moves to the next piece, and Tab from there reaches its button.
 */
export const TabsToObservationButtons = meta.story({
	args: { card: { ...workWithoutAnAddress, state: "closed" }, onOpenObservation: fn() },
	play: async ({ canvas }) => {
		const timeline = canvas.getByRole("list", { name: "Where it happened" });
		const [first, second] = within(timeline).getAllByRole("listitem");
		const [firstObservation, secondObservation] = within(timeline).getAllByRole("button");
		canvas.getByRole("button", { name: "Learn more about this practice" }).focus();
		await userEvent.tab();
		await expect(first).toHaveFocus();
		await userEvent.tab();
		await expect(firstObservation).toHaveFocus();
		await expect(firstObservation).toHaveAccessibleName(
			"Open the observation on #backend-review, 12 August",
		);
		await userEvent.keyboard("{ArrowRight}");
		await expect(firstObservation).toHaveFocus();
		await userEvent.tab({ shift: true });
		await expect(first).toHaveFocus();
		await userEvent.keyboard("{ArrowRight}");
		await expect(second).toHaveFocus();
		await userEvent.tab();
		await expect(secondObservation).toHaveFocus();
		await expect(timeline.parentElement).not.toHaveAttribute("tabindex");
	},
});

/**
 * The practice's review rules changed after the card was written: it closes unresolved, keeps its
 * evidence, wears no wash, draws no clean-work meter, and says why under "Work reviewed for this practice".
 */
export const Closed = meta.story({
	args: {
		card: {
			...card,
			state: "closed",
			cleanWork: twoClean,
			condition: [text("Closed on 9 September · the practice’s review rules changed")],
			timestamp: inStoryYear("09-09T09:00"),
			preparedAt: inStoryYear("09-08T09:00"),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Closed")).toBeVisible();
		await expect(canvas.queryByText("Resolved")).toBeNull();
		await expect(canvas.queryByRole("meter")).toBeNull();
		await expect(canvas.getByText("Closed 9 September")).toBeVisible();
		await expect(
			canvas.getByText("Closed on 9 September · the practice’s review rules changed"),
		).toBeVisible();
		// Closed unresolved, and no answer reopens it.
		await expect(canvas.queryByRole("group", { name: "Or mark it yourself" })).toBeNull();
	},
});

/**
 * Withdrawn by a workspace admin: the notice alone, with none of the old words, evidence, next step, meter
 * or answer buttons, and nothing that reads as a resolution.
 */
export const Withdrawn = meta.story({
	args: {
		card: {
			...card,
			headline: card.practiceName,
			body: "",
			nextStep: "",
			condition: [],
			reviewedWork: [],
			cleanWork: [],
			state: "withdrawn",
			timestamp: inStoryYear("09-12T09:00"),
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { name: "This feedback was withdrawn" }),
		).toBeVisible();
		await expect(canvas.getByText("Withdrawn 12 September")).toBeVisible();
		await expect(canvas.queryByText("Next step")).toBeNull();
		// None of its words show, so there is nothing to label as written by Hephaestus.
		await expect(canvas.queryByText(WRITTEN_BY_HEPHAESTUS)).toBeNull();
		await expect(canvas.queryByRole("meter")).toBeNull();
		await expect(canvas.queryByText("Resolved")).toBeNull();
		await expect(canvas.queryByRole("group", { name: "Or mark it yourself" })).toBeNull();
		await expect(canvas.queryByRole("list", { name: "Where it happened" })).toBeNull();
		await expect(canvas.queryByText(/^Recurring in /u)).toBeNull();
		await expect(
			canvas.queryByRole("button", { name: "Learn more about this practice" }),
		).toBeNull();
		await expect(canvas.queryByRole("button", { name: "Helpful" })).toBeNull();
	},
});

/** Every response control waits, and only the control that wrote shows the spinner. Send waits without claiming to send. */
export const RatingPending = meta.story({
	args: {
		card: { ...card, state: "open" },
		usefulness: "HELPFUL",
		openBand: "comment",
		pending: true,
		pendingControl: "rating",
	},
	play: async ({ canvas }) => {
		const helpful = canvas.getByRole("button", { name: "Helpful", pressed: true });
		const notHelpful = canvas.getByRole("button", { name: "Not helpful", pressed: false });
		await expect(helpful).toHaveAttribute("aria-disabled", "true");
		await expect(notHelpful).toHaveAttribute("aria-disabled", "true");
		await waitFor(
			async () => expect(helpful.querySelector('[data-slot="spinner"]')).toBeVisible(),
			{ timeout: 3000 },
		);
		await expect(notHelpful.querySelector('[data-slot="spinner"]')).toBeNull();
		await expect(canvas.getByRole("button", { name: "Send" })).toBeDisabled();
	},
});

/**
 * Mounted where nothing can be rated or opened — a surface that only shows the card — it draws
 * no control it cannot answer: hidden, not disabled, since no press could ever unlock them.
 */
export const WithoutHandlers = meta.story({
	args: {
		card: { ...card, state: "open" },
		onRate: undefined,
		onSendComment: undefined,
		onSkipComment: undefined,
		onResolve: undefined,
		onLearnMore: undefined,
		onOpenPractice: undefined,
		onOpenGroup: undefined,
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button", { name: "Helpful" })).toBeNull();
		await expect(canvas.queryByRole("button", { name: "Not helpful" })).toBeNull();
		await expect(canvas.queryByRole("button", { name: "I fixed this" })).toBeNull();
		await expect(
			canvas.queryByRole("button", { name: "Learn more about this practice" }),
		).toBeNull();
		await expect(
			canvas.queryByRole("button", { name: "Scope the change to one concern" }),
		).toBeNull();
		await expect(canvas.queryByRole("button", { name: "Packaging work for review" })).toBeNull();
	},
});

/**
 * On a phone: the zones stack and the page does not scroll sideways; the timeline scrolls in
 * its own box, opened at the newest work, and the meter and the answers stack under it, full width.
 */
export const Mobile = meta.story({
	args: { card: { ...card, state: "open", cleanWork: twoClean } },
	parameters: {
		chromatic: { viewports: [320, 390] },
	},
	globals: { viewport: { value: "reflow" } },
	play: async (context) => {
		await expectNoPageOverflow();
		const box = context.canvas.getByRole("list", { name: "Where it happened" }).parentElement;
		if (!box) {
			throw new Error("Expected the timeline's box.");
		}
		await expect(box.scrollWidth).toBeGreaterThan(box.clientWidth);
		await expect(box.scrollLeft).toBeGreaterThan(0);
		// The status and the action stack under the timeline.
		const line = box.getBoundingClientRect();
		const meter = context.canvas.getByRole("meter", { name: "Clean work in a row" });
		const answers = context.canvas.getByRole("group", { name: "Or mark it yourself" });
		await expect(meter.getBoundingClientRect().top).toBeGreaterThanOrEqual(line.bottom);
		await expect(answers.getBoundingClientRect().top).toBeGreaterThanOrEqual(
			meter.getBoundingClientRect().bottom,
		);
		// Stacked, the block takes the zone's full width, the meter's bar with it.
		const block = context.canvasElement.querySelector("[data-progress-status]");
		const zone = block?.parentElement?.getBoundingClientRect();
		await expect(
			Math.abs((block?.getBoundingClientRect().width ?? 0) - (zone?.width ?? 1)),
		).toBeLessThan(1);
		await expect(Math.abs(meter.getBoundingClientRect().width - (zone?.width ?? 1))).toBeLessThan(
			1,
		);
	},
});

/** Dark theme: the explanation, the band and the timeline keep their contrast. */
export const Dark = meta.story({
	args: { card: { ...card, state: "open", cleanWork: twoClean } },
	globals: { theme: "dark" },
	play: async ({ args, canvas }) => {
		await expect(canvas.getByRole("article", { name: headlineOf(args.card) })).toBeVisible();
	},
});

/** Hidden from assistive technology: the list's `aria-busy` says it is loading. */
export const Loading = meta.story({
	render: () => <PracticeFeedbackCardSkeleton />,
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("article")).toBeNull();
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

/**
 * The copy of this feedback on the work, under the work reviewed, behind a control that starts
 * closed. Its commands sit above the card's link, so a press on one does not open the practice.
 */
export const WithCopyOnTheWork = meta.story({
	args: {
		card: withCopy({ copyState: "POSTED" }),
		copy: (
			<CopyOnTheWork
				state={{
					status: "ready",
					copy: {
						revision: "rev-1",
						allowedCommands: ["WITHDRAW"],
						copyState: "POSTED",
						item: pullRequest(42),
						postedAt: inStoryYear("09-10T09:00"),
						copies: [
							{
								id: "c-1",
								kind: "REVIEW",
								postedAt: inStoryYear("09-10T09:00"),
								externalUrl: "https://github.com/acme/shop/pull/42#pullrequestreview-1",
							},
						],
						problems: [],
					},
				}}
				onConfirm={fn()}
			/>
		),
	},
	play: async ({ args, canvas, userEvent: user }) => {
		// Closed at first, so nothing of the copy is mounted, and so nothing of it is read.
		await expect(canvas.queryByRole("region", { name: "Copy on the work" })).toBeNull();
		await user.click(canvas.getByRole("button", { name: "Copy on the work" }));
		const section = within(await canvas.findByRole("region", { name: "Copy on the work" }));
		await expect(section.getByText("The copy is on the work.")).toBeVisible();
		// Open, only the copy's own read speaks.
		await expect(canvas.getAllByText("The copy is on the work.")).toHaveLength(1);
		await user.click(section.getByRole("button", { name: "Withdraw" }));
		const dialog = await screen.findByRole("alertdialog");
		await expect(dialog).toBeVisible();
		await expect(within(dialog).getByText(/1 copy on #42/u)).toBeVisible();
		await expect(args.onLearnMore).not.toHaveBeenCalled();
	},
});

/** The copy's own read is under way: a skeleton, with the rest of the card in place. */
export const CopyOnTheWorkLoading = meta.story({
	args: {
		card: withCopy({ copyState: "STAGED" }),
		copy: <CopyOnTheWork state={{ status: "loading" }} onConfirm={fn()} />,
	},
	play: async ({ canvas, userEvent: user }) => {
		await user.click(canvas.getByRole("button", { name: "Copy on the work" }));
		await expect(await canvas.findByRole("region", { name: "Copy on the work" })).toBeVisible();
	},
});

/** The copy's read failed: the card's own words stay, and the copy says it could not load. */
export const CopyOnTheWorkFailed = meta.story({
	args: {
		card: withCopy({ copyState: "STAGED" }),
		copy: (
			<CopyOnTheWork
				state={{
					status: "error",
					error: { status: 503, title: "Service Unavailable" },
					onRetry: fn(),
					pending: false,
				}}
				onConfirm={fn()}
			/>
		),
	},
	play: async ({ canvas, userEvent: user }) => {
		await user.click(canvas.getByRole("button", { name: "Copy on the work" }));
		await expect(await canvas.findByText("We could not load the copy on the work")).toBeVisible();
	},
});

/** The copy's read found none for this feedback: the opened control says so. */
export const CopyOnTheWorkAbsent = meta.story({
	args: { card: withCopy({ copyState: "POSTED" }), copy: <NoCopyOnTheWork /> },
	play: async ({ canvas, userEvent: user }) => {
		await user.click(canvas.getByRole("button", { name: "Copy on the work" }));
		await expect(await canvas.findByText("There is no copy on the work to show.")).toBeVisible();
	},
});

/** Closed, the control says the state of the copy in one line, and nothing of the copy is mounted. */
const saysWhenClosed =
	(line: string) =>
	async ({ canvas }: { canvas: StoryContext["canvas"] }) => {
		const control = canvas.getByRole("button", { name: "Copy on the work" });
		await expect(control).toHaveAttribute("aria-expanded", "false");
		await expect(control).toHaveAccessibleDescription(line);
		await expect(canvas.getByText(line)).toBeVisible();
		await expect(canvas.queryByRole("region", { name: "Copy on the work" })).toBeNull();
	};

/** The deadline that a closed card may not hide: after it, the copy is not posted. */
export const CopyStaged = meta.story({
	args: {
		card: withCopy({ copyState: "STAGED", deadlineAt: inStoryYear("09-10T14:00") }),
		copy: <NoCopyOnTheWork />,
	},
	play: saysWhenClosed(
		"The copy is ready. Hephaestus posts it on the work. If posting has not started by 10 September, 2:00 pm, the copy is not posted.",
	),
});

export const CopyStagedWithoutADeadline = meta.story({
	args: { card: withCopy({ copyState: "STAGED" }), copy: <NoCopyOnTheWork /> },
	play: saysWhenClosed("The copy is ready. Hephaestus posts it on the work."),
});

export const CopyPosting = meta.story({
	args: { card: withCopy({ copyState: "POSTING" }), copy: <NoCopyOnTheWork /> },
	play: saysWhenClosed("Hephaestus is posting the copy on the work."),
});

export const CopyReadbackFailed = meta.story({
	args: { card: withCopy({ copyState: "READBACK_FAILED" }), copy: <NoCopyOnTheWork /> },
	play: saysWhenClosed(
		"Hephaestus could not confirm that the copy is on the work. An admin can check it again.",
	),
});

export const CopyPosted = meta.story({
	args: { card: withCopy({ copyState: "POSTED" }), copy: <NoCopyOnTheWork /> },
	play: saysWhenClosed("The copy is on the work."),
});

export const CopyWithdrawn = meta.story({
	args: { card: withCopy({ copyState: "WITHDRAWN" }), copy: <NoCopyOnTheWork /> },
	play: saysWhenClosed("You took the copy off the work."),
});

export const CopyDeadlinePassed = meta.story({
	args: { card: withCopy({ copyState: "DEADLINE_PASSED" }), copy: <NoCopyOnTheWork /> },
	play: saysWhenClosed("The copy was not posted in time."),
});

export const CopyWithheld = meta.story({
	args: { card: withCopy({ copyState: "WITHHELD" }), copy: <NoCopyOnTheWork /> },
	play: saysWhenClosed("The copy was not posted on the work."),
});

/** A later review of the same work updated the copy: the newer card manages it. */
export const CopyUpdatedLater = meta.story({
	args: { card: withCopy({ copyState: "UPDATED_LATER" }), copy: <NoCopyOnTheWork /> },
	play: saysWhenClosed(
		"A later review of this work updated the copy. Use the newer card for this work to manage it.",
	),
});

export const CopyNeverPut = meta.story({
	args: { card: withCopy({ copyState: "NONE" }), copy: <NoCopyOnTheWork /> },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button", { name: "Copy on the work" })).toBeNull();
		await expect(canvas.queryByText(/no copy/iu)).toBeNull();
	},
});

export const CopyStateUnknown = meta.story({
	args: { card: withCopy({ copyState: "UNKNOWN" }), copy: <NoCopyOnTheWork /> },
	play: saysWhenClosed("The copy on the work has a state that this page cannot show."),
});

/** The empty case: the page read knows no copy for this reader, so the card says nothing about one. */
export const WithoutACopy = meta.story({
	args: { card: { ...card, state: "open" }, copy: <NoCopyOnTheWork /> },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button", { name: "Copy on the work" })).toBeNull();
	},
});

/** A card whose words the page cannot show, with the copy on the work in this state. */
const copyOnly = (copySummary: CopySummary): CopyOnlyFeedbackCardEntry => ({
	kind: "copy-only",
	feedbackId: card.feedbackId,
	work: pullRequest(42),
	preparedAt: inStoryYear("09-09T14:10"),
	copySummary,
});

/** What the card read says about the copy, before the commands it offers. */
type CardReadCopy = CopyOnTheWorkData & Pick<CopyCommands, "revision">;

/** The card read of a copy on #42 that the person took off the work. */
const withdrawnCopy = {
	revision: "rev-2",
	copyState: "WITHDRAWN",
	item: pullRequest(42),
	// The card read of a card that shows only its copy carries none of the copy's words.
	words: { notes: [] },
	withdrawnAt: inStoryYear("09-11T09:00"),
	withdrawnBy: "PERSON",
} satisfies CardReadCopy;

/** The card read of a copy on #42 that is on the work. */
const postedCopy = {
	revision: "rev-1",
	copyState: "POSTED",
	item: pullRequest(42),
	postedAt: inStoryYear("09-10T09:00"),
	copies: [
		{
			id: "c-1",
			kind: "REVIEW",
			postedAt: inStoryYear("09-10T09:00"),
			externalUrl: "https://github.com/acme/shop/pull/42#pullrequestreview-1",
		},
	],
	problems: [],
} satisfies CardReadCopy;

/** A copy-only card shows the work and the copy, and none of the words or answers of the feedback. */
const showsOnlyTheCopy = async ({ canvas }: { canvas: StoryContext["canvas"] }) => {
	await expect(
		canvas.getByRole("article", { name: "This page no longer shows this feedback" }),
	).toBeVisible();
	await expect(canvas.getByText("Only its copy on the work shows here.")).toBeVisible();
	await expect(canvas.getByRole("link", { name: /#42/u })).toBeVisible();
	await expect(canvas.queryByText("Why this was raised")).toBeNull();
	await expect(canvas.queryByText("Next step")).toBeNull();
	await expect(canvas.queryByText(WRITTEN_BY_HEPHAESTUS)).toBeNull();
	await expect(canvas.queryByRole("meter")).toBeNull();
	await expect(canvas.queryByText("New")).toBeNull();
	await expect(canvas.queryByRole("group", { name: "Rate this feedback" })).toBeNull();
	await expect(canvas.queryByRole("group", { name: "Or mark it yourself" })).toBeNull();
};

/**
 * The page cannot show the words of this feedback: newer feedback replaced it before anyone
 * answered it, the practice no longer sends feedback to the page, or its observations are gone. The
 * copy on the work is still there, so the card keeps the work and the copy with its commands, and
 * nothing else. The rating and answer handlers are passed and draw nothing.
 */
export const CopyOnly = meta.story({
	args: {
		card: copyOnly({ copyState: "POSTED" }),
		copy: (
			<CopyOnTheWork
				copyOnly
				state={{ status: "ready", copy: { ...postedCopy, allowedCommands: ["WITHDRAW"] } }}
				onConfirm={fn()}
			/>
		),
	},
	play: async (context) => {
		await showsOnlyTheCopy(context);
		const { canvas, userEvent: user } = context;
		await expect(canvas.getByText("The copy is on the work.")).toBeVisible();
		await user.click(canvas.getByRole("button", { name: "Copy on the work" }));
		const section = within(await canvas.findByRole("region", { name: "Copy on the work" }));
		await expect(section.getByRole("button", { name: "Withdraw" })).toBeVisible();
	},
});

/** The person took the copy off the work from this card, and can put it back from it. */
export const CopyOnlyWithdrawn = meta.story({
	args: {
		card: copyOnly({ copyState: "WITHDRAWN" }),
		copy: (
			<CopyOnTheWork
				copyOnly
				state={{ status: "ready", copy: { ...withdrawnCopy, allowedCommands: ["POST_EXACT"] } }}
				onConfirm={fn()}
			/>
		),
	},
	play: async (context) => {
		await showsOnlyTheCopy(context);
		const { canvas, userEvent: user } = context;
		await expect(canvas.getByText("You took the copy off the work.")).toBeVisible();
		await user.click(canvas.getByRole("button", { name: "Copy on the work" }));
		const section = within(await canvas.findByRole("region", { name: "Copy on the work" }));
		// The person never read the words on this card, so the restore speaks of the copy.
		await expect(
			section.getByRole("button", { name: "Put the copy back on the work" }),
		).toBeVisible();
		// The page no longer shows this feedback, so the section says nothing of the page keeping it.
		await expect(section.queryByText(/practice page keeps/u)).toBeNull();
	},
});

/** A command on the copy runs: the card says so and offers no command until it ends. */
export const CopyOnlySending = meta.story({
	args: {
		card: copyOnly({ copyState: "POSTED" }),
		copy: (
			<CopyOnTheWork
				copyOnly
				state={{
					status: "ready",
					copy: { ...postedCopy, allowedCommands: [], pendingCommand: { command: "WITHDRAW" } },
				}}
				onConfirm={fn()}
			/>
		),
	},
	play: async (context) => {
		await showsOnlyTheCopy(context);
		const { canvas, userEvent: user } = context;
		await user.click(canvas.getByRole("button", { name: "Copy on the work" }));
		const section = within(await canvas.findByRole("region", { name: "Copy on the work" }));
		await expect(section.getByRole("status")).toHaveTextContent("Taking the copy off the work…");
		await expect(section.queryByRole("button", { name: "Withdraw" })).toBeNull();
	},
});

/**
 * The work merged before the copy went back, so the restore was refused. The card stays for as long
 * as the page shows a closed card, so the person reads why, and offers no command.
 */
export const CopyOnlyRefused = meta.story({
	args: {
		card: copyOnly({ copyState: "WITHDRAWN" }),
		copy: (
			<CopyOnTheWork
				copyOnly
				state={{ status: "ready", copy: { ...withdrawnCopy, allowedCommands: [] } }}
				outcome={{ kind: "refused", reason: "work-moved-on" }}
				onConfirm={fn()}
			/>
		),
	},
	play: async (context) => {
		await showsOnlyTheCopy(context);
		const { canvas, userEvent: user } = context;
		await user.click(canvas.getByRole("button", { name: "Copy on the work" }));
		const section = within(await canvas.findByRole("region", { name: "Copy on the work" }));
		await expect(
			section.getByText("The work was merged, closed or updated first, so nothing was posted."),
		).toBeVisible();
		await expect(
			section.queryByRole("button", { name: "Put the copy back on the work" }),
		).toBeNull();
	},
});

/** The copy's own read is under way: a skeleton under the work. */
export const CopyOnlyLoading = meta.story({
	args: {
		card: copyOnly({ copyState: "POSTED" }),
		copy: <CopyOnTheWork copyOnly state={{ status: "loading" }} onConfirm={fn()} />,
	},
	play: async (context) => {
		await showsOnlyTheCopy(context);
		const { canvas, userEvent: user } = context;
		await user.click(canvas.getByRole("button", { name: "Copy on the work" }));
		await expect(await canvas.findByRole("region", { name: "Copy on the work" })).toBeVisible();
	},
});

/** The copy's read failed: the card says so, and offers to read it again. */
export const CopyOnlyFailed = meta.story({
	args: {
		card: copyOnly({ copyState: "POSTED" }),
		copy: (
			<CopyOnTheWork
				copyOnly
				state={{
					status: "error",
					error: { status: 503, title: "Service Unavailable" },
					onRetry: fn(),
					pending: false,
				}}
				onConfirm={fn()}
			/>
		),
	},
	play: async (context) => {
		await showsOnlyTheCopy(context);
		const { canvas, userEvent: user } = context;
		await user.click(canvas.getByRole("button", { name: "Copy on the work" }));
		await expect(await canvas.findByText("We could not load the copy on the work")).toBeVisible();
	},
});

export const UnverifiedHistory = meta.story({
	args: { card: { ...card, unverifiedHistory: true } },
	play: async ({ canvas }) => {
		canvas.getByText(
			"Unverified history from an earlier review. It does not show whether the current standard is met.",
		);
	},
});

/**
 * Each piece of work opens the observation that recorded it from its marker, "Open the
 * observation", and its number still opens the work itself.
 */
export const OpensItsObservation = meta.story({
	args: {
		card: {
			...card,
			state: "open",
			reviewedWork: card.reviewedWork.map((piece, index) => ({
				...piece,
				observationId: `evidence-${index}`,
			})),
			cleanWork: twoClean.map((piece, index) => ({ ...piece, observationId: `clean-${index}` })),
		},
		onOpenObservation: fn(),
	},
	play: async ({ args, canvas }) => {
		const timeline = within(canvas.getByRole("list", { name: "Where it happened" }));
		const open = timeline.getByRole("button", {
			name: "Open the observation on #22, 11 September",
		});
		await expectTouchTarget(open);
		await userEvent.click(open);
		await expect(args.onOpenObservation).toHaveBeenCalledWith({
			observationId: "clean-1",
			ref: pullRequest(22),
		});
		await expect(timeline.getAllByRole("button")).toHaveLength(5);
		await expect(timeline.getByRole("link", { name: /^#22/u })).toHaveAttribute(
			"href",
			pullRequest(22).url,
		);
	},
});

/** Work without an observation, as an example's, opens nothing from its marker. */
export const WorkWithoutAnObservation = meta.story({
	args: { card: { ...card, state: "open", cleanWork: twoClean }, onOpenObservation: fn() },
	play: async ({ canvas }) => {
		const timeline = within(canvas.getByRole("list", { name: "Where it happened" }));
		await expect(timeline.queryByRole("button")).toBeNull();
		await expect(timeline.getAllByRole("link")).toHaveLength(5);
	},
});
