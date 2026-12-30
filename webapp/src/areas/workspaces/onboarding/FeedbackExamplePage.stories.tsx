import { expect, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";
import { withStandardPage } from "@/stories/decorators";

import { renderExampleObservation } from "@/stories/feedback-example-observation";
import { expectNoPageOverflow, expectTargetSize } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";
import { STORY_NOW } from "@/stories/story-clock";

import { feedbackExample } from "./feedback-example";
import { FeedbackExamplePage, type FeedbackExampleView } from "./FeedbackExamplePage";

const EXAMPLE = feedbackExample(new Date(STORY_NOW));

/**
 * A made-up piece of feedback that a new member follows before their own first review: the card, the
 * review behind it with the lines it cites, and the revised work. The route gives each view its own
 * address; here a story's state stands in for it. It has no loading or error state: the example is
 * the page's own data, and it reads nothing.
 */
const meta = preview.meta({
	decorators: [withStandardPage],
	component: FeedbackExamplePage,
	tags: ["page"],
	parameters: { layout: "fullscreen", chromatic: { viewports: [320, 1440] } },
	args: {
		example: EXAMPLE,
		view: "card",
		viewLink: () => <a href="#step" />,
		leaveLink: <a href="#leave" />,
		renderObservation: renderExampleObservation,
	},
	render: (args) => (
		<Stateful initial={args.view}>
			{(view, setView) => (
				<FeedbackExamplePage
					{...args}
					view={view}
					viewLink={(step: FeedbackExampleView) => (
						<a
							href={`#${step}`}
							onClick={(event) => {
								event.preventDefault();
								setView(step);
							}}
						/>
					)}
				/>
			)}
		</Stateful>
	),
});

/** The card: labeled as an example on every view, with no rating to press, so nothing can be saved. */
export const Card = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("region", { name: "This is an example, not your work" }),
		).toBeVisible();
		await expect(
			canvas.getByText("Bug fixes arrive without a test that would catch the bug again"),
		).toBeVisible();
		await expect(
			canvas.getByText(/Two reviews found missing tests in separate changes/u),
		).toBeVisible();
		await expect(canvas.queryByRole("button", { name: /useful/iu })).toBeNull();
		await expect(canvas.getByRole("listitem", { current: "step" })).toHaveTextContent(
			"The feedback card",
		);
		await expect(canvas.getByRole("link", { name: "Leave the example" })).toHaveAttribute(
			"href",
			"#leave",
		);
	},
});

export const GitLab = meta.story({
	args: {
		example: feedbackExample(new Date(STORY_NOW), [
			{
				kind: "scm.pull_request",
				provider: "GITLAB",
				name: { one: "merge request", many: "merge requests" },
			},
		]),
	},
	play: async ({ canvas }) => {
		const explanation = canvas.getByText(/fixed the coupon check/u);
		await expect(explanation).toBeVisible();
		await expect(explanation).toHaveTextContent(/!28 fixed.*!34 fixed/u);
		await expect(canvas.getByText("Recurring in two merge requests")).toBeVisible();
	},
});

/** The site is already known while the workspace loads the list of work kinds. */
export const GitLabEvidence = meta.story({
	args: {
		view: "evidence",
		example: feedbackExample(
			new Date(STORY_NOW),
			[],
			[
				{
					availability: "AVAILABLE",
					kind: "site",
					id: "gitlab-shop",
					origin: { provider: "GITLAB", name: "GitLab", sourceKey: "gitlab-shop" },
					noun: { one: "site", many: "sites" },
					title: "GitLab",
				},
			],
		),
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { name: "What the review found on !34" }),
		).toBeVisible();
		await expect(canvas.getByText(/A made-up merge request/u)).toBeVisible();
		await expect(canvas.queryByText(/pull request|#34/u)).toBeNull();
	},
});

/** What the review found: the problem, the lines it cites, and where the review looked for a test. */
export const Evidence = meta.story({
	args: { view: "evidence" },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { level: 2, name: "What the review found on #34" }),
		).toBeVisible();
		await expect(canvas.getByText("No test covers a discounted total")).toBeVisible();
		await expect(canvas.getByRole("figure", { name: /total\.ts/u })).toBeVisible();
		await expect(canvas.getByText(/a test that checks a discounted cart total/u)).toBeVisible();
	},
});

/** The revised work: the next review found the test and cites it; the way out ends the example. */
export const Revision = meta.story({
	args: { view: "revision" },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("A test now checks the discounted total from the bug report"),
		).toBeVisible();
		await expect(canvas.getByRole("figure", { name: /total\.test\.ts/u })).toBeVisible();
		await expect(canvas.queryByRole("link", { name: /^Next:/u })).toBeNull();
		for (const name of ["Leave the example", "Finish the example"]) {
			await expect(canvas.getByRole("link", { name })).toHaveAttribute("href", "#leave");
		}
	},
});

/**
 * Keyboard only, at 320px: Enter on Next moves to the next step and puts focus on its heading, and
 * the page is never wider than the screen. The card's timeline scrolls inside itself, as it does on
 * the Practice profile.
 */
export const KeyboardAt320 = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, userEvent }) => {
		await expectNoPageOverflow();
		const sentence = canvas.getByText(/Two reviews found missing tests in separate changes/u);
		const label = within(sentence).getByText("web-shop#34");
		await expect(label.getClientRects()).toHaveLength(1);
		const mark = within(sentence).getByRole("img").getBoundingClientRect();
		const bounds = label.getBoundingClientRect();
		await expect(mark.bottom).toBeGreaterThan(bounds.top);
		await expect(mark.top).toBeLessThan(bounds.bottom);
		for (const [next, heading] of [
			["Next: What the review found", "What the review found on #34"],
			["Next: The revised work", "The revised work: #34 after the new commit"],
		] as const) {
			const link = canvas.getByRole("link", { name: next });
			await expectTargetSize(link);
			link.focus();
			await userEvent.keyboard("{Enter}");
			const title = await canvas.findByRole("heading", { level: 2, name: heading });
			await waitFor(async () => expect(title).toHaveFocus());
			await expectNoPageOverflow();
		}
		// Back to the first step from the step list, still by keyboard.
		const steps = canvas.getByRole("navigation", { name: "Steps of the example" });
		within(steps).getByRole("link", { name: "The feedback card" }).focus();
		await userEvent.keyboard("{Enter}");
		await waitFor(async () =>
			expect(canvas.getByRole("heading", { level: 2, name: "The feedback card" })).toHaveFocus(),
		);
	},
});

/** Dark mode: the label, the card and the cited code keep their contrast. */
export const Dark = meta.story({
	args: { view: "evidence" },
	globals: { theme: "dark" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("figure", { name: /total\.ts/u })).toBeVisible();
	},
});
