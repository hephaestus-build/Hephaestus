import { expect, fn, userEvent, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { useFeedbackRatings } from "@/app/feedback-ratings-example";
import { Button } from "@/components/ui/button";
import { Stateful } from "@/stories/stateful";

import { exampleCards } from "@/domain/feedback/feedback-card-examples";
import { CARD_GUIDANCE } from "@/domain/feedback/feedback-card-guidance";
import { ADMINS_CAN_READ_ANSWERS } from "@/domain/feedback/FeedbackCardList";
import { FeedbackSection, type FeedbackSectionProps } from "./FeedbackSection";

const NO_CARDS = { open: [], resolved: [] };

/** The section with a tab that changes, as its route gives it. */
function WithTabs(props: FeedbackSectionProps) {
	return (
		<Stateful initial={props.tab}>
			{(tab, setTab) => (
				<FeedbackSection
					{...props}
					tab={tab}
					onTabChange={(next) => {
						props.onTabChange(next);
						setTab(next);
					}}
				/>
			)}
		</Stateful>
	);
}

function WithCards(props: FeedbackSectionProps) {
	return <WithTabs {...props} cards={exampleCards(useFeedbackRatings())} />;
}

const meta = preview.meta({
	component: FeedbackSection,
	parameters: { layout: "padded" },
	args: {
		title: "From Hephaestus",
		foldAfter: 2,
		tab: "open",
		onTabChange: fn(),
		cards: NO_CARDS,
		state: { status: "ready" },
	},
	argTypes: {
		cards: { control: false },
		firstRun: { control: false },
		state: { control: false },
	},
	render: (args) => <WithCards {...args} />,
});

/** The open cards first, under the sentence that says who reads an answer. */
export const Open = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 2, name: "From Hephaestus" })).toBeVisible();
		const tabs = within(canvas.getByRole("tablist", { name: "Feedback" })).getAllByRole("tab");
		// Two cards that the work resolved and one that the reader marked: the name covers both.
		await expect(tabs.map((tab) => tab.textContent)).toStrictEqual([
			"Open 6",
			"Resolved and closed 3",
		]);
		await expect(canvas.getByText(ADMINS_CAN_READ_ANSWERS)).toBeVisible();
		// The two newest cards, and a button for the other four.
		await expect(
			within(canvas.getByRole("list", { name: "Open feedback" })).getAllByRole("article"),
		).toHaveLength(2);
		await expect(canvas.getByRole("button", { name: "Show 4 more cards" })).toBeVisible();
	},
});

export const ResolvedAndClosed = meta.story({
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("tab", { name: /^Resolved and closed/u }));
		await expect(args.onTabChange).toHaveBeenCalledWith("resolved");
		const list = await canvas.findByRole("list", { name: "Resolved and closed feedback" });
		await expect(within(list).getAllByRole("article")).toHaveLength(2);
		await expect(
			within(canvas.getByRole("tabpanel")).getByRole("button", { name: "Show 1 more card" }),
		).toBeVisible();
	},
});

/**
 * The reader unfolds the older cards and starts a disagreement on the last one, then looks at the
 * other tab. Back on Open, the cards are still unfolded and the reason is still in its field.
 */
export const ADraftSurvivesATabChange = meta.story({
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Show 4 more cards" }));
		const open = canvas.getByRole("list", { name: "Open feedback" });
		const last = within(open).getAllByRole("article").at(-1) ?? open;
		await userEvent.click(within(last).getByRole("button", { name: "Disagree" }));
		await userEvent.type(await within(last).findByRole("textbox"), "The refactor was agreed.");
		await userEvent.click(canvas.getByRole("tab", { name: /^Resolved and closed/u }));
		await expect(
			await canvas.findByRole("list", { name: "Resolved and closed feedback" }),
		).toBeVisible();
		await userEvent.click(canvas.getByRole("tab", { name: /^Open/u }));
		const again = await canvas.findByRole("list", { name: "Open feedback" });
		await expect(within(again).getAllByRole("article")).toHaveLength(6);
		await expect(within(again).getByRole("textbox")).toHaveValue("The refactor was agreed.");
	},
});

/** The newest read failed. The cards of the read before stay, under a notice with Retry. */
export const ARefreshFailed = meta.story({
	args: {
		state: {
			status: "ready",
			refreshFailure: { error: { status: 503 }, pending: false, onRetry: fn() },
		},
	},
	play: async ({ args: { state }, canvas }) => {
		await expect(canvas.getByText("Your feedback may be out of date")).toBeVisible();
		await expect(canvas.getAllByRole("article")).toHaveLength(2);
		await userEvent.click(canvas.getByRole("button", { name: /retry/iu }));
		await expect(state.status === "ready" && state.refreshFailure?.onRetry).toHaveBeenCalledOnce();
	},
});

/**
 * A refresh fails while the reader writes a disagreement. The cards of the read before stay, and so
 * does the reason. The notice says that the cards can be out of date. After the next read it goes.
 */
export const ADraftSurvivesAFailedRefresh = meta.story({
	render: (args) => (
		<Stateful initial={false}>
			{(failed, setFailed) => (
				<>
					<WithCards
						{...args}
						state={{
							status: "ready",
							refreshFailure: failed
								? { error: { status: 503 }, pending: false, onRetry: () => setFailed(false) }
								: undefined,
						}}
					/>
					<Button variant="outline" size="sm" onClick={() => setFailed(true)}>
						Fail the next refresh
					</Button>
				</>
			)}
		</Stateful>
	),
	play: async ({ canvas }) => {
		const [first] = canvas.getAllByRole("article");
		await userEvent.click(
			within(first ?? canvas.getByRole("list")).getByRole("button", { name: "Disagree" }),
		);
		await userEvent.type(await canvas.findByRole("textbox"), "The refactor was agreed.");
		await userEvent.click(canvas.getByRole("button", { name: "Fail the next refresh" }));
		await expect(await canvas.findByText("Your feedback may be out of date")).toBeVisible();
		// Each read of the field is a new one: a field of a list that was built again is empty.
		await expect(canvas.getByRole("textbox")).toHaveValue("The refactor was agreed.");
		await userEvent.click(canvas.getByRole("button", { name: /retry/iu }));
		await waitFor(async () =>
			expect(canvas.queryByText("Your feedback may be out of date")).toBeNull(),
		);
		await expect(canvas.getByRole("textbox")).toHaveValue("The refactor was agreed.");
	},
});

/**
 * No card yet: each tab says what comes there. No answer can be given, so the sentence that says
 * who reads an answer is absent.
 */
export const NoFeedbackYet = meta.story({
	render: (args) => <WithTabs {...args} />,
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No open feedback")).toBeVisible();
		await expect(canvas.getByText(CARD_GUIDANCE)).toBeVisible();
		await expect(canvas.queryByText(ADMINS_CAN_READ_ANSWERS)).toBeNull();
		await userEvent.click(canvas.getByRole("tab", { name: /^Resolved and closed/u }));
		await expect(await canvas.findByText("No resolved or closed feedback yet")).toBeVisible();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	render: (args) => <WithTabs {...args} />,
	play: async ({ canvas }) => {
		await waitFor(async () =>
			expect(canvas.getByRole("status")).toHaveTextContent("Loading your feedback"),
		);
		// A count would be a claim that the read has not made yet.
		await expect(canvas.getByRole("tab", { name: "Open" })).toBeVisible();
	},
});

/** A read that failed shows no card, also when the route still holds the cards of a read before. */
export const LoadFailed = meta.story({
	args: { state: { status: "error", pending: false, error: null, onRetry: fn() } },
	play: async ({ args: { state }, canvas }) => {
		await expect(canvas.getByText("We could not load your feedback")).toBeVisible();
		await expect(canvas.queryByRole("article")).toBeNull();
		await expect(canvas.queryByRole("tab")).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: /retry/iu }));
		await expect(state.status === "error" && state.onRetry).toHaveBeenCalledOnce();
	},
});

/** After Retry loads the section, focus goes to its heading. */
export const FocusAfterRetry = meta.story({
	render: (args) => (
		<Stateful initial={false}>
			{(loaded, setLoaded) => (
				<FeedbackSection
					{...args}
					state={
						loaded
							? { status: "ready" }
							: { status: "error", pending: false, error: null, onRetry: () => setLoaded(true) }
					}
				/>
			)}
		</Stateful>
	),
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: /retry/iu }));
		await waitFor(async () =>
			expect(canvas.getByRole("heading", { name: "From Hephaestus" })).toHaveFocus(),
		);
	},
});
