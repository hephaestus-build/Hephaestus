import { expect, fn, userEvent, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { Stateful } from "@/stories/stateful";

import { useExampleCards } from "@/domain/feedback/feedback-card-examples";
import { ADMINS_CAN_READ_ANSWERS } from "@/domain/feedback/FeedbackCardList";
import { FeedbackFromHephaestus, type FeedbackFromHephaestusProps } from "./FeedbackFromHephaestus";

const NO_CARDS = { open: [], resolved: [] };

/** The section with the example cards and a tab that changes. */
function WithCards(props: FeedbackFromHephaestusProps) {
	const cards = useExampleCards();
	return (
		<Stateful initial={props.tab}>
			{(tab, setTab) => (
				<FeedbackFromHephaestus
					{...props}
					cards={cards}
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

const meta = preview.meta({
	component: FeedbackFromHephaestus,
	parameters: { layout: "padded" },
	args: { tab: "open", onTabChange: fn(), cards: NO_CARDS, state: { status: "ready" } },
	argTypes: { cards: { control: false }, state: { control: false } },
	render: (args) => <WithCards {...args} />,
});

/** The open cards first, under the sentence that says who reads an answer. */
export const Open = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 2, name: "From Hephaestus" })).toBeVisible();
		const tabs = within(canvas.getByRole("tablist", { name: "Feedback" })).getAllByRole("tab");
		await expect(tabs.map((tab) => tab.textContent)).toStrictEqual(["Open 6", "Resolved 3"]);
		await expect(canvas.getByText(ADMINS_CAN_READ_ANSWERS)).toBeVisible();
		// The two newest cards, and a button for the other four.
		await expect(
			within(canvas.getByRole("list", { name: "Open feedback" })).getAllByRole("article"),
		).toHaveLength(2);
		await expect(canvas.getByRole("button", { name: "Show 4 more cards" })).toBeVisible();
	},
});

export const Resolved = meta.story({
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("tab", { name: /^Resolved/u }));
		await expect(args.onTabChange).toHaveBeenCalledWith("resolved");
		await expect(
			within(await canvas.findByRole("list", { name: "Resolved feedback" })).getAllByRole(
				"article",
			),
		).toHaveLength(2);
		await expect(canvas.getByRole("button", { name: "Show 1 more card" })).toBeVisible();
	},
});

/** No card yet: the tab says when a card appears. No answer can be given, so the sentence is absent. */
export const NoFeedbackYet = meta.story({
	render: (args) => <FeedbackFromHephaestus {...args} />,
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No open feedback")).toBeVisible();
		await expect(canvas.getByText(/A card appears when reviews find problems/u)).toBeVisible();
		await expect(canvas.queryByText(ADMINS_CAN_READ_ANSWERS)).toBeNull();
	},
});

export const NothingResolvedYet = meta.story({
	args: { tab: "resolved" },
	render: (args) => <FeedbackFromHephaestus {...args} />,
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No resolved feedback yet")).toBeVisible();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	render: (args) => <FeedbackFromHephaestus {...args} />,
	play: async ({ canvas }) => {
		await waitFor(async () =>
			expect(canvas.getByRole("status")).toHaveTextContent("Loading your feedback"),
		);
		// A count would be a claim that the read has not made yet.
		await expect(canvas.getByRole("tab", { name: "Open" })).toBeVisible();
	},
});

export const LoadFailed = meta.story({
	args: { state: { status: "error", pending: false, error: null, onRetry: fn() } },
	render: (args) => <FeedbackFromHephaestus {...args} />,
	play: async ({ args: { state }, canvas }) => {
		await expect(canvas.getByText("We could not load your feedback")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: /retry/iu }));
		await expect(state.status === "error" && state.onRetry).toHaveBeenCalledOnce();
	},
});

/** After Retry loads the section, focus goes to its heading. */
export const FocusAfterRetry = meta.story({
	render: (args) => (
		<Stateful initial={false}>
			{(loaded, setLoaded) => (
				<FeedbackFromHephaestus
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
