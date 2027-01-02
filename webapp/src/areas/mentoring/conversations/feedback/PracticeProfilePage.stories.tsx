import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { PageHeader } from "@/components/patterns/page/PageHeader";
import { GROUP_COLORS_NOTE } from "@/domain/learning/group-visuals";
import { asTabOf, MENTORING } from "@/stories/entry-tabs";
import { expectDismissed, expectSettledVisible } from "@/stories/overlay";
import { ALL_FEEDBACK_CARDS } from "@/stories/practice-feedback-cards-story-mock-data";
import { practiceProfilePageParts } from "@/stories/practice-profile-page-parts";
import {
	groups,
	LATEST_REVIEW,
	practiceStandings,
	pullRequest,
} from "@/stories/practice-profile-story-mock-data";
import { expectNoPageOverflow } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";
import { inStoryYear } from "@/stories/story-clock";
import { precedes } from "@/test/dom";

import { withStandardPage } from "@/stories/decorators";
import { CopyOnTheWork } from "./CopyOnTheWork";
import { DEFAULT_FEEDBACK_TAB } from "./feedback-search";
import { PracticeProfilePage } from "./PracticeProfilePage";
import { PracticeProfilePageHeader, YOUR_FEEDBACK } from "./PracticeProfilePageHeader";

const meta = preview.meta({
	decorators: [withStandardPage],
	component: PracticeProfilePage,
	parameters: { layout: "fullscreen" },
	tags: ["page"],
	args: {
		...practiceProfilePageParts({
			latestReview: LATEST_REVIEW,
			practices: practiceStandings,
			groups,
		}),
		groups,
		feedbackCards: ALL_FEEDBACK_CARDS,
		onOpenGroup: fn(),
		onOpenPractice: fn(),
		feedbackTab: DEFAULT_FEEDBACK_TAB,
		onFeedbackTabChange: fn(),
		state: { status: "ready" },
	},
	argTypes: {
		header: { control: false },
		failedHeader: { control: false },
		firstRun: { control: false },
		aiChoiceNotice: { control: false },
	},
});

export const Default = meta.story({
	play: async ({ args, canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1, name: "Practices" })).toBeVisible();
		// The table of every practice is a level over the page, not a section of it.
		await expect(canvas.queryByRole("table", { name: "All practice groups" })).toBeNull();
		// The cards sit under their own sub-heading and a tab row that opens on the open ones.
		await expect(
			canvas.getByRole("heading", { level: 2, name: "Recurring feedback" }),
		).toBeVisible();
		const tabs = within(canvas.getByRole("tablist", { name: "Feedback" })).getAllByRole("tab");
		await expect(tabs.map((tab) => tab.textContent)).toStrictEqual([
			"Open 6",
			"Resolved and closed 3",
			"All 9",
		]);
		await expect(canvas.getByRole("tab", { name: /^Open/u })).toHaveAttribute(
			"aria-selected",
			"true",
		);
		const articles = canvas.getAllByRole("article");
		await expect(articles).toHaveLength(6);
		// Room between the cards, so each card's own edge parts it from the next: they do not touch.
		const [first, second] = articles;
		await expect(
			(second?.getBoundingClientRect().top ?? 0) - (first?.getBoundingClientRect().bottom ?? 0),
		).toBeGreaterThan(0);
		await expect(canvas.getByText("Newest first")).toBeVisible();
		// A real link: the level it opens is an address, so it opens in a new tab and reloads.
		await expect(canvas.getByRole("link", { name: "See all practice groups" })).toHaveAttribute(
			"href",
			expect.stringContaining("practice-groups:all"),
		);
		// Practices going well are counted in the header's standings, with no section of their own:
		// the feedback is the first section under the header.
		await expect(practiceStandings.some((practice) => practice.standing === "STRENGTH")).toBe(true);
		await expect(canvas.queryByRole("heading", { name: "Going well" })).toBeNull();
		const firstSection = canvas.getByRole("heading", {
			level: 2,
			name: "Recurring feedback",
		});
		await expect(canvas.getAllByRole("heading", { level: 2 })[0]).toBe(firstSection);
		await expect(
			precedes(canvas.getByRole("heading", { level: 1, name: "Practices" }), firstSection),
		).toBe(true);
		await expect(canvas.queryByRole("img", { name: "Ask Hephaestus" })).toBeNull();
		await expect(canvas.queryByText("What changed")).toBeNull();
		// A card's practice pill opens the practice's level on its default tab; its "Learn more" asks
		// for the Guide tab, where the practice is explained.
		const [card] = canvas.getAllByRole("article");
		if (!card) {
			throw new Error("The Open tab shows a card");
		}
		const practice = within(card).getByRole("button", { name: "Scope the change to one concern" });
		practice.focus();
		await userEvent.keyboard("{Enter}");
		await expect(args.onOpenPractice).toHaveBeenLastCalledWith("scope-one-reviewable-change");
		const learnMore = within(card).getByRole("button", { name: "Learn more about this practice" });
		learnMore.focus();
		await userEvent.keyboard("{Enter}");
		await expect(args.onOpenPractice).toHaveBeenCalledTimes(2);
		await expect(args.onOpenPractice).toHaveBeenLastCalledWith(
			"scope-one-reviewable-change",
			"guide",
		);
		// The card's group name opens the group the page knows by that slug.
		await userEvent.click(within(card).getByRole("button", { name: "Packaging work for review" }));
		await expect(args.onOpenGroup).toHaveBeenLastCalledWith(groups[0]);
	},
});

/** When a card appears and goes, and what the group colors mean, beside the cards they explain. */
export const ExplainsTheCards = meta.story({
	play: async ({ canvas }) => {
		const trigger = canvas.getByRole("button", { name: "About feedback cards" });
		canvas.getByRole("tab", { name: "Open 6" }).focus();
		await userEvent.tab({ shift: true });
		await expect(trigger).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		const explanation = await screen.findByRole("dialog", { name: "About feedback cards" });
		await expectSettledVisible(explanation);
		const panel = within(explanation);
		await expect(
			panel.getByText(/problems with the same practice in at least two pieces of your work/u),
		).toBeVisible();
		await expect(
			panel.getByText(/no problems with the practice in several pieces of work in a row/u),
		).toBeVisible();
		await expect(panel.getByText(GROUP_COLORS_NOTE)).toBeVisible();
		await userEvent.keyboard("{Escape}");
		await expectDismissed();
		await expect(trigger).toHaveFocus();
	},
});

/** Each tab filters the cards in place. */
export const FeedbackTabs = meta.story({
	render: (args) => (
		<Stateful initial={args.feedbackTab}>
			{(tab, setTab) => (
				<PracticeProfilePage
					{...args}
					feedbackTab={tab}
					onFeedbackTabChange={(next) => {
						args.onFeedbackTabChange(next);
						setTab(next);
					}}
				/>
			)}
		</Stateful>
	),
	play: async ({ args, canvas }) => {
		const articles = () => canvas.getAllByRole("article");
		const first = () => {
			const [card] = articles();
			if (!card) {
				throw new Error("The tab lists at least one card");
			}
			return card;
		};
		const open = canvas.getByRole("tab", { name: "Open 6" });
		const resolved = canvas.getByRole("tab", { name: "Resolved and closed 3" });
		const all = canvas.getByRole("tab", { name: "All 9" });
		open.focus();
		await userEvent.keyboard("{ArrowRight}");
		await waitFor(async () => expect(resolved).toHaveFocus());
		await canvas.findByRole("tabpanel", { name: "Resolved and closed 3" });
		await expect(args.onFeedbackTabChange).toHaveBeenLastCalledWith("resolved");
		await expect(articles()).toHaveLength(3);
		await expect(within(first()).getByText("Resolved")).toBeVisible();
		await expect(articles()[0]).toHaveTextContent("Descriptions named the what, rarely the why");

		await userEvent.keyboard("{ArrowRight}");
		await waitFor(async () => expect(all).toHaveFocus());
		await canvas.findByRole("tabpanel", { name: "All 9" });
		await expect(articles()).toHaveLength(9);
		await expect(articles()[0]).toHaveTextContent("Created 9 September, 2:10 pm");

		await userEvent.keyboard("{Home}");
		await waitFor(async () => expect(open).toHaveFocus());
		await canvas.findByRole("tabpanel", { name: "Open 6" });
		await expect(articles()).toHaveLength(6);
		await expect(articles()[0]).toHaveTextContent("Pull requests bundle a fix with a refactor");
		await expect(within(first()).getByText("New")).toBeVisible();
	},
});

/**
 * Only their copy on the work keeps these cards: the page no longer shows the words of their
 * feedback. They are no open feedback and resolved nothing, so only "All" lists them.
 */
export const CopyOnlyCards = meta.story({
	args: {
		feedbackCards: [],
		copyOnlyCards: [
			{
				kind: "copy-only",
				feedbackId: "copy-only-42",
				work: pullRequest(42),
				preparedAt: inStoryYear("09-10T09:00"),
				copySummary: { copyState: "POSTED" },
			},
		],
		removalProps: () => ({ onRemoveComments: fn() }),
		renderCopy: () => (
			<CopyOnTheWork
				copyOnly
				state={{
					status: "ready",
					copy: {
						copyState: "POSTED",
						item: pullRequest(42),
						postedAt: inStoryYear("09-10T09:00"),
						copies: ["1", "2"].map((id) => ({
							id,
							kind: "LINE_NOTE",
							postedAt: inStoryYear("09-10T09:00"),
							externalUrl: `https://github.com/acme/shop/pull/42#discussion_r${id}`,
						})),
						problems: [],
					},
				}}
			/>
		),
		feedbackTab: "open",
	},
	render: FeedbackTabs.input.render,
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No open feedback yet")).toBeVisible();
		await expect(canvas.queryByRole("article")).toBeNull();
		await userEvent.click(canvas.getByRole("tab", { name: /^All/u }));
		await canvas.findByRole("tabpanel", { name: /^All/u });
		await expect(
			canvas.getByRole("article", { name: "This page no longer shows this feedback" }),
		).toBeVisible();
		await expect(canvas.queryByText("No open feedback yet")).toBeNull();
		// The confirmation links to each comment that goes, because the card shows none of the words.
		await userEvent.click(canvas.getByRole("button", { name: "Disagree" }));
		const dialog = within(await screen.findByRole("alertdialog"));
		await expect(dialog.getAllByRole("link", { name: /on the work/u })).toHaveLength(2);
	},
});

export const ColdStart = meta.story({
	args: {
		...practiceProfilePageParts({ practices: [], groups }),
		feedbackCards: [],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No open feedback yet")).toBeVisible();
		await expect(
			canvas.getByText(
				"A card appears when reviews find problems with the same practice in at least two pieces of your work. Comments stay on the original work.",
			),
		).toBeVisible();
		await expect(canvas.queryByRole("article")).toBeNull();
		await expect(canvas.queryByText("Latest review")).toBeNull();
		await expect(canvas.queryByRole("img", { name: "Ask Hephaestus" })).toBeNull();
	},
});

export const FirstReviewStopped = meta.story({
	args: {
		...practiceProfilePageParts({
			practices: [],
			groups,
			firstRun: {
				workspaceName: "Project team",
				readiness: { blocker: null, events: ["pull_request.opened"] },
				finishedWithoutChecks: { ...LATEST_REVIEW, status: "FAILED" },
			},
		}),
		feedbackCards: [],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Review failed")).toBeVisible();
		await expect(canvas.getByText("Your review stopped before the first check")).toBeVisible();
	},
});

/**
 * Day one with the server's word: the empty feedback list says what starts a review, and the
 * legend waits closed under the introduction.
 */
export const DayOne = meta.story({
	args: {
		...practiceProfilePageParts({
			practices: [],
			groups,
			firstRun: {
				workspaceName: "Intro course",
				readiness: {
					blocker: null,
					events: ["pull_request.opened", "pull_request.ready_for_review"],
				},
			},
		}),
		feedbackCards: [],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No review recorded for your work yet")).toBeVisible();
		await expect(canvas.queryByText("No open feedback yet")).toBeNull();
	},
});

/** The reader has feedback from before, and their choice now keeps new reviews from their work. */
export const AiChoiceStopsNewReviews = meta.story({
	args: practiceProfilePageParts({
		latestReview: LATEST_REVIEW,
		practices: practiceStandings,
		groups,
		firstRun: {
			workspaceName: "Project team",
			readiness: { blocker: "NO_IN_HOUSE_MODEL", events: [] },
			aiChoiceLink: (label) => <a href="#ai-choice">{label}</a>,
		},
	}),
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("article").length).toBeGreaterThan(0);
		await expect(canvas.getByText("No in-house model reviews your work here yet")).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Change your AI choice" })).toBeVisible();
	},
});

/** A reason that is not the reader's choice does not stand over their feedback. */
export const OtherReasonStopsNewReviews = meta.story({
	args: practiceProfilePageParts({
		latestReview: LATEST_REVIEW,
		practices: practiceStandings,
		groups,
		firstRun: {
			workspaceName: "Project team",
			readiness: { blocker: "NO_MODEL", events: [] },
		},
	}),
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("article").length).toBeGreaterThan(0);
		await expect(canvas.queryByText("No review model is ready for your work")).toBeNull();
	},
});

/** "Resolved and closed" says what would move a card here, rather than repeating the other tabs. */
export const NothingResolvedYet = meta.story({
	args: {
		...practiceProfilePageParts({ practices: [], groups }),
		feedbackCards: [],
		feedbackTab: "resolved",
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No resolved or closed feedback yet")).toBeVisible();
		await expect(
			canvas.getByText(
				"This tab includes cards your work resolved, cards you marked yourself, and cards that closed after a disagreement or a change to the practice.",
			),
		).toBeVisible();
	},
});

/** The card list is a skeleton of two cards, and the tabs carry no counts yet. */
export const Loading = meta.story({
	args: {
		...practiceProfilePageParts({ practices: [], groups: [], loading: true }),
		groups: [],
		feedbackCards: [],
		state: { status: "loading" },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("tab", { name: "Open" })).toBeVisible();
		await expect(canvas.queryByRole("article")).toBeNull();
	},
});

export const LoadFailed = meta.story({
	args: {
		...practiceProfilePageParts({ practices: [], groups: [] }),
		groups: [],
		feedbackCards: [],
		state: {
			status: "error",
			pending: false,
			error: new Error("Practice standings are unavailable right now"),
			onRetry: fn(),
		},
	},
	play: async ({ args: { state }, canvas }) => {
		await expect(canvas.getByText("We could not load your practices")).toBeVisible();
		// The reader still knows which page failed.
		await expect(canvas.getByRole("heading", { level: 1, name: "Practices" })).toBeVisible();
		// A failed load makes no claim about the work: no count, no empty tab, no cold-start copy.
		await expect(canvas.queryByText("No practices set up yet")).toBeNull();
		await expect(canvas.queryByRole("tab")).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(state.status === "error" && state.onRetry).toHaveBeenCalledOnce();
	},
});

export const MobileReflow = meta.story({
	parameters: {
		chromatic: { viewports: [320] },
	},
	globals: { viewport: { value: "reflow" } },
	play: expectNoPageOverflow,
});

export const RetryPending = meta.story({
	args: { state: { status: "error", error: { status: 503 }, onRetry: fn(), pending: true } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Retrying…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/**
 * Mentoring: Feedback. The same cards as on Practices: Yours, under the name and the tabs of Mentoring
 * and without the standing, which stays on Practices.
 */
export const MentoringFeedback = meta.story({
	decorators: [asTabOf(MENTORING)],
	parameters: { router: { initialUrl: "/w/acme/feedback" } },
	args: {
		header: <PracticeProfilePageHeader {...YOUR_FEEDBACK} latestReview={LATEST_REVIEW} />,
		failedHeader: <PageHeader {...YOUR_FEEDBACK} />,
		errorTitle: YOUR_FEEDBACK.errorTitle,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1, name: "Mentoring" })).toBeVisible();
		const tabs = within(canvas.getByRole("navigation", { name: "Mentoring" }));
		await expect(tabs.getByRole("link", { name: "Feedback" })).toHaveAttribute(
			"aria-current",
			"page",
		);
		await expect(canvas.queryByText(/practices in \d+ groups/u)).toBeNull();
		await expect(canvas.getByRole("link", { name: /Latest review/u })).toBeVisible();
		await expect(canvas.getAllByRole("article")).toHaveLength(6);
	},
});

/** A person whom no review has reached yet reads what a card is, under the tabs of Mentoring. */
export const MentoringFeedbackEmpty = meta.story({
	...MentoringFeedback.input,
	args: {
		...MentoringFeedback.input.args,
		header: <PracticeProfilePageHeader {...YOUR_FEEDBACK} />,
		feedbackCards: [],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No open feedback yet")).toBeVisible();
		await expect(canvas.getByText("No review recorded yet")).toBeVisible();
	},
});

export const MentoringFeedbackFailed = meta.story({
	...MentoringFeedback.input,
	args: {
		...MentoringFeedback.input.args,
		state: { status: "error", error: new Error("offline"), onRetry: fn(), pending: false },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load your feedback")).toBeVisible();
		await expect(canvas.getByRole("heading", { level: 1, name: "Mentoring" })).toBeVisible();
	},
});

export const MentoringFeedbackOnPhone = meta.story({
	...MentoringFeedback.input,
	globals: { viewport: { value: "phone390" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Plans" })).toBeVisible();
		await expectNoPageOverflow();
	},
});
