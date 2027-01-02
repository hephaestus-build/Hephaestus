import { expect, fn, userEvent, within } from "storybook/test";
import preview from "#.storybook/preview";

import { useFeedbackRatings } from "@/app/feedback-ratings-example";
import { Button } from "@/components/ui/button";
import { exampleCards } from "@/domain/feedback/feedback-card-examples";
import { firstReviewLinks } from "@/domain/items/first-review-links";
import { competencies, storyReader, withoutQuestions } from "@/domain/learning/competency-examples";
import { storyLink } from "@/domain/learning/learning-examples";
import { withStandardPage } from "@/stories/decorators";
import { focusSectionIn, inFocusSection, nothingInFocusSection } from "@/stories/profile-focus";
import { expectNoPageOverflow } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";
import { precedes } from "@/test/dom";

import type { FeedbackTab } from "@/domain/feedback/feedback-card-model";
import { ProfilePage, type ProfilePageProps } from "./ProfilePage";

const feedback = {
	tab: "open",
	onTabChange: fn(),
	cards: { open: [], resolved: [] },
	state: { status: "ready" },
} satisfies ProfilePageProps["feedback"];

const areas = { competencies, entryLink: storyLink, state: { status: "ready" as const } };

const readiness = {
	workspaceName: "Acme",
	readiness: { blocker: null, events: ["pull_request.opened", "pull_request.review_submitted"] },
	...firstReviewLinks({ workspaceSlug: "acme", isAdmin: false, returnTo: "/w/acme/profile" }),
} satisfies ProfilePageProps["readiness"];

const refused = {
	status: "error",
	pending: false,
	error: { status: 403 },
	onRetry: fn(),
} as const;

const statuses = (row: HTMLElement) => within(row).getByRole("list", { name: /by status$/u });

/** The page with tabs that change, as its route gives them. */
function WithTabs(props: ProfilePageProps) {
	return (
		<Stateful<FeedbackTab> initial={props.feedback.tab}>
			{(tab, setTab) => (
				<ProfilePage {...props} feedback={{ ...props.feedback, tab, onTabChange: setTab }} />
			)}
		</Stateful>
	);
}

/** The page with today's cards. */
function WithCards(props: ProfilePageProps) {
	return (
		<WithTabs
			{...props}
			feedback={{ ...props.feedback, cards: exampleCards(useFeedbackRatings()) }}
		/>
	);
}

const meta = preview.meta({
	decorators: [withStandardPage],
	component: ProfilePage,
	parameters: { layout: "fullscreen" },
	tags: ["page"],
	args: { readiness, feedback, focus: inFocusSection, areas, reader: storyReader },
	render: (args) => <WithCards {...args} />,
	argTypes: {
		readiness: { control: false },
		feedback: { control: false },
		focus: { control: false },
		areas: { control: false },
	},
});

/** Three sections, in the order in which the reader acts on them. No list of reviews: it is under Reviews. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1, name: "Profile" })).toBeVisible();
		await expect(
			canvas.getAllByRole("heading", { level: 2 }).map((heading) => heading.textContent),
		).toStrictEqual(["From Hephaestus", "In focus", "Development areas"]);
		await expect(canvas.queryByText(/recent reviews|latest review/iu)).toBeNull();
		// Reviews of this work run, so nothing says what starts one.
		await expect(canvas.queryByText(/No review of your work yet/u)).toBeNull();
		// The page says who can see it before the first section, and also without a card.
		const who = canvas.getByText(/^Only you can open this page\./u);
		await expect(who).toHaveTextContent(
			"Workspace admins can read the text of your feedback cards, and not your goals.",
		);
		await expect(
			precedes(who, canvas.getByRole("heading", { level: 2, name: "From Hephaestus" })),
		).toBe(true);
		await expect(within(who).getByRole("link", { name: /Who can see what/u })).toBeVisible();
		// In focus and Development areas count the questions of a competency from one read.
		const inFocus = canvas.getByRole("link", { name: "Packaging work for review" });
		const inAreas = canvas.getByRole("link", { name: /^Packaging work for review.+/u });
		await expect(statuses(inFocus.closest("li") ?? inFocus).textContent).toBe(
			statuses(inAreas).textContent,
		);
	},
});

/** The tabs of the first section work on the page as they do alone. */
export const TheOtherTab = meta.story({
	play: async ({ canvas }) => {
		const tab = canvas.getByRole("tab", { name: /^Resolved and closed/u });
		await userEvent.click(tab);
		await expect(tab).toHaveAttribute("aria-selected", "true");
		await expect(
			await canvas.findByRole("list", { name: "Resolved and closed feedback" }),
		).toBeVisible();
	},
});

/** The page belongs to one account in one workspace. For another, it starts again. */
export const AnotherReaderStartsAgain = meta.story({
	render: (args) => (
		<Stateful initial="ada">
			{(account, setAccount) => (
				<>
					<Button variant="outline" onClick={() => setAccount("grace")}>
						Switch account
					</Button>
					<WithCards {...args} reader={{ ...args.reader, account }} />
				</>
			)}
		</Stateful>
	),
	play: async ({ canvas }) => {
		const cards = () =>
			within(canvas.getByRole("list", { name: "Open feedback" })).getAllByRole("article");
		await userEvent.click(canvas.getByRole("button", { name: "Show 4 more cards" }));
		await expect(cards()).toHaveLength(6);
		await userEvent.click(canvas.getByRole("button", { name: "Switch account" }));
		await expect(cards()).toHaveLength(2);
	},
});

/** A first visit: the page says what starts a review, and each section what comes there. */
export const FirstVisit = meta.story({
	render: (args) => <WithTabs {...args} />,
	args: {
		focus: nothingInFocusSection,
		areas: {
			...areas,
			competencies: withoutQuestions,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No review of your work yet")).toBeVisible();
		await expect(canvas.getByText("you submit a review")).toBeVisible();
		await expect(canvas.getByText("No open feedback")).toBeVisible();
		await expect(canvas.getByText("Nothing in focus")).toBeVisible();
		await expect(canvas.getByText(/^No questions to show\./u)).toBeVisible();
		await userEvent.click(canvas.getByRole("tab", { name: /^Resolved and closed/u }));
		await expect(await canvas.findByText("No resolved or closed feedback yet")).toBeVisible();
	},
});

/** No model is ready. The page says so above what earlier reviews found, which stays in view. */
export const NoModel = meta.story({
	args: { readiness: { ...readiness, readiness: { blocker: "NO_MODEL", events: [] } } },
	play: async ({ canvas }) => {
		const notice = canvas.getByText("No review model is ready for your work");
		await expect(
			precedes(notice, canvas.getByRole("heading", { level: 2, name: "From Hephaestus" })),
		).toBe(true);
		await expect(
			within(canvas.getByRole("list", { name: "Open feedback" })).getAllByRole("article"),
		).toHaveLength(2);
	},
});

/** The page does not say that no review ran while it still reads what reviews found. */
export const Loading = meta.story({
	render: (args) => <WithTabs {...args} />,
	args: {
		feedback: { ...feedback, state: { status: "loading" } },
		focus: focusSectionIn({ status: "loading" }),
		areas: { ...areas, competencies: [], state: { status: "loading" } },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("heading", { level: 2 })).toHaveLength(3);
		await expect(canvas.queryByText("No review of your work yet")).toBeNull();
		await expect(canvas.queryByText("No open feedback")).toBeNull();
	},
});

/** The reader lost access. No section shows anything of an earlier read. */
export const NoAccess = meta.story({
	args: {
		readiness: undefined,
		feedback: { ...feedback, state: refused },
		focus: focusSectionIn(refused),
		areas: { ...areas, state: refused },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText(/^You do not have access/u)).toHaveLength(3);
		await expect(canvas.queryByRole("article")).toBeNull();
		await expect(canvas.queryByText("Packaging work for review")).toBeNull();
		await expect(canvas.queryByRole("button", { name: /retry/iu })).toBeNull();
	},
});

/**
 * One section fails alone. The other two stay in view and in use. The page still holds the
 * competencies of an earlier read, and shows no count from them.
 */
export const OneSectionFailed = meta.story({
	args: {
		areas: { ...areas, state: { status: "error", pending: false, error: null, onRetry: fn() } },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load the competencies")).toBeVisible();
		await expect(
			within(canvas.getByRole("list", { name: "Open feedback" })).getAllByRole("article"),
		).toHaveLength(2);
		// The counts of In focus come from the read that failed. Its goals stay in view and in use.
		const inFocus = canvas.getByRole("list", { name: "In focus" });
		await expect(within(inFocus).queryByRole("list", { name: /by status$/u })).toBeNull();
		await expect(
			within(inFocus).getByRole("button", { name: "Actions for Packaging work for review" }),
		).toBeEnabled();
	},
});

export const OnAPhone = meta.story({
	globals: { viewport: { value: "phone390" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});

export const Dark = meta.story({ globals: { theme: "dark" } });
