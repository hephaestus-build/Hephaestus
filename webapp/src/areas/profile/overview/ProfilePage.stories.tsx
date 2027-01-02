import { expect, fn, userEvent, within } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import { exampleCards } from "@/domain/feedback/feedback-card-examples";
import { competencies, storyReader, withoutQuestions } from "@/domain/learning/competency-examples";
import { storyLink } from "@/domain/learning/learning-examples";
import { withStandardPage } from "@/stories/decorators";
import { useFeedbackRatings } from "@/stories/feedback-ratings";
import { expectNoPageOverflow } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";
import { precedes } from "@/test/dom";

import type { FeedbackFromHephaestusProps, ProfileFeedbackTab } from "./FeedbackFromHephaestus";
import { everyChoice, focusChoices, focusItems, goalsLink, tryNext } from "./profile-examples";
import { ProfilePage, type ProfilePageProps } from "./ProfilePage";

const feedback = {
	tab: "open",
	onTabChange: fn(),
	cards: { open: [], resolved: [] },
	state: { status: "ready" },
} satisfies FeedbackFromHephaestusProps;

const focus = {
	items: focusItems,
	choices: focusChoices,
	entryLink: storyLink,
	goalsLink,
	tryNext,
	onChoose: fn(),
	onWriteGoal: fn(),
	onReached: fn(),
	onRemove: fn(),
	state: { status: "ready" as const },
};

const areas = { competencies, entryLink: storyLink, state: { status: "ready" as const } };

const statuses = (row: HTMLElement) => within(row).getByRole("list", { name: /by status$/u });

/** The page with tabs that change, as its route gives them. */
function WithTabs(props: ProfilePageProps) {
	return (
		<Stateful<ProfileFeedbackTab> initial={props.feedback.tab}>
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
	args: { feedback, focus, areas, reader: storyReader },
	render: (args) => <WithCards {...args} />,
	argTypes: {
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

/** A first visit: each section says what comes there and how. */
export const FirstVisit = meta.story({
	render: (args) => <WithTabs {...args} />,
	args: {
		// Nothing is in focus, so every outcome is a choice.
		focus: { ...focus, items: [], choices: everyChoice },
		areas: {
			...areas,
			competencies: withoutQuestions,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No open feedback")).toBeVisible();
		await expect(canvas.getByText("Nothing in focus")).toBeVisible();
		await expect(canvas.getByText(/^No questions to show\./u)).toBeVisible();
		await userEvent.click(canvas.getByRole("tab", { name: /^Resolved and closed/u }));
		await expect(await canvas.findByText("No resolved or closed feedback yet")).toBeVisible();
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
