import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { storyLink } from "@/domain/learning/competency-examples";
import { expectNoPageOverflow } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";

import { type FocusItem, InFocus, type InFocusProps } from "./InFocus";
import {
	focusChoices,
	focusItems,
	failingTestFirst,
	goalInOwnWords,
	goalsLink,
	noChoiceLeft,
	packagingWithAGoal,
	questionsByOutcome,
	testingWithoutAGoal,
	tryNext,
} from "./profile-examples";

/** The section with a list that changes a moment after the reader's action, as a saved change does. */
function WithChanges({ items: initial, ...props }: InFocusProps) {
	return (
		<Stateful initial={initial}>
			{(items, setItems) => {
				const later = (next: readonly FocusItem[]) => {
					setTimeout(() => setItems(next), 100);
				};
				return (
					<InFocus
						{...props}
						items={items}
						onReached={(item) => later(items.filter((other) => other.id !== item.id))}
						onChoose={() => later([...items, testingWithoutAGoal])}
					/>
				);
			}}
		</Stateful>
	);
}

const meta = preview.meta({
	component: InFocus,
	parameters: { layout: "padded" },
	args: {
		items: focusItems,
		choices: focusChoices,
		entryLink: storyLink,
		goalsLink,
		questions: questionsByOutcome,
		tryNext,
		onChoose: fn(),
		onWriteGoal: fn(),
		onReached: fn(),
		onRemove: fn(),
		state: { status: "ready" },
	},
	argTypes: {
		state: { control: false },
		entryLink: { control: false },
		goalsLink: { control: false },
	},
});

/** A competency with a goal, a competency without one, a learning outcome, and a goal in own words. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		// The rows themselves: a row holds a list of its own, with the counts by status.
		const [withGoal, withoutGoal, outcome, goalOnly] = [
			...canvas.getByRole("list", { name: "In focus" }).children,
		].filter((row) => row instanceof HTMLElement);
		await expect(
			within(withGoal ?? document.body).getByRole("link", { name: "Packaging work for review" }),
		).toHaveAttribute("href", "#packaging-work-for-review");
		await expect(
			within(withGoal ?? document.body).getByText(/Keep each pull request to one concern/u),
		).toBeVisible();
		// The statuses of the competency's questions, as in the list of all competencies.
		await expect(
			within(withGoal ?? document.body).getByRole("list", {
				name: "Questions of Packaging work for review by status",
			}),
		).toBeVisible();
		await expect(
			within(withGoal ?? document.body).getByRole("link", { name: /^Split your next pull/u }),
		).toHaveAttribute("href", "#split-a-pull-request");
		await expect(within(withoutGoal ?? document.body).getByText(/No goal yet/u)).toBeVisible();
		await expect(within(withoutGoal ?? document.body).queryByText(/Try this/u)).toBeNull();
		await expect(
			within(outcome ?? document.body).getByText("Learning outcome of Testing your changes"),
		).toBeVisible();
		// The outcome says what the reader wants to be able to do, so the row asks for no goal.
		await expect(within(outcome ?? document.body).queryByText(/No goal yet/u)).toBeNull();
		await expect(
			// Who started it, and not who wrote it: the reader can replace every word.
			within(goalOnly ?? document.body).getByText("Hephaestus started this goal after you agreed."),
		).toBeVisible();
		await expect(canvas.getByRole("link", { name: "All goals and preferences" })).toHaveAttribute(
			"href",
			"#goals-and-preferences",
		);
	},
});

/** Nothing chosen yet: the section says what comes here, and the button stands in the empty state. */
export const NothingInFocus = meta.story({
	args: { items: [] },
	play: async ({ args, canvas }) => {
		await expect(canvas.getByText("Nothing in focus")).toBeVisible();
		await expect(canvas.getByText(/^Choose a competency or a learning outcome/u)).toBeVisible();
		// A goal belongs to the account. The section says how far it goes before the reader writes one.
		await expect(
			canvas.getByText(
				/A goal that names no competency or outcome goes with you to each workspace\.$/u,
			),
		).toBeVisible();
		// A goal that the reader reached is not in focus. The link to every goal is the way back to it.
		await expect(canvas.getByRole("link", { name: "All goals and preferences" })).toHaveAttribute(
			"href",
			"#goals-and-preferences",
		);
		await expect(canvas.getAllByRole("button", { name: "Add to focus" })).toHaveLength(1);
		await userEvent.click(canvas.getByRole("button", { name: "Add to focus" }));
		const choice = await screen.findByRole("option", { name: "Acting on review feedback" });
		// The choice saves at once, so it says what it changes before an assistant can press it.
		await expect(choice).toHaveAttribute(
			"data-agent-confirm",
			"Adds Acting on review feedback to what you have in focus.",
		);
		await userEvent.click(choice);
		await expect(args.onChoose).toHaveBeenCalledWith("acting-on-review-feedback");
	},
});

/** A workspace without competencies: the section offers only what it can do. */
export const NothingInFocusAndNothingToChoose = meta.story({
	args: { items: [], choices: [] },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Write a goal in your own words.")).toBeVisible();
		await expect(canvas.queryByText(/Choose a competency/u)).toBeNull();
		await expect(canvas.getByRole("button", { name: "Add a goal" })).toBeVisible();
	},
});

/** A learning outcome is a choice of its own. A search for its competency finds it too. */
export const AddALearningOutcome = meta.story({
	play: async ({ args, canvas }) => {
		const add = canvas.getByRole("button", { name: "Add to focus" });
		await userEvent.click(add);
		await expect(
			await screen.findByRole("combobox", { name: "Search competencies and learning outcomes" }),
		).toHaveFocus();
		// What is in focus already stays in the list, so the reader sees where the rest belongs.
		await expect(
			screen.getByRole("option", { name: /^Packaging work for review/u }),
		).toHaveAttribute("aria-disabled", "true");
		await userEvent.keyboard("packaging work");
		await expect(await screen.findAllByRole("option")).toHaveLength(3);
		await expect(screen.queryByRole("option", { name: "Acting on review feedback" })).toBeNull();
		await userEvent.keyboard("{ArrowDown}{Enter}");
		await expect(args.onChoose).toHaveBeenCalledWith("explain-the-change");
		await waitFor(async () => expect(add).toHaveFocus());
	},
});

/** A goal in the reader's own words stays in reach, also when the search finds nothing. */
export const AddAGoalInYourOwnWords = meta.story({
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Add to focus" }));
		await userEvent.type(await screen.findByRole("combobox"), "public speaking");
		await expect(await screen.findByText("Nothing matches your search.")).toBeVisible();
		await userEvent.click(screen.getByRole("button", { name: "Write a goal in your own words" }));
		await expect(args.onWriteGoal).toHaveBeenCalledWith();
	},
});

/** With everything in focus there is nothing to choose, so the button opens the goal at once. */
export const NoChoiceLeft = meta.story({
	args: { choices: noChoiceLeft },
	play: async ({ args, canvas }) => {
		await expect(canvas.queryByRole("button", { name: "Add to focus" })).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Add a goal" }));
		await expect(args.onWriteGoal).toHaveBeenCalledWith();
	},
});

/** The choices on a phone. */
export const ChoicesOnAPhone = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Add to focus" }));
		await expect(await screen.findByRole("combobox")).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const AddAGoalForACompetency = meta.story({
	play: async ({ args, canvas }) => {
		// The name of the competency is part of the button's name: two rows can have this button.
		await userEvent.click(
			canvas.getByRole("button", { name: "Add a goal for Testing your changes" }),
		);
		await expect(args.onWriteGoal).toHaveBeenCalledWith(testingWithoutAGoal);
	},
});

/** A goal can be edited, marked as reached or taken out of focus. All three by keyboard. */
export const ActionsOfAGoal = meta.story({
	play: async ({ args, canvas }) => {
		const actions = canvas.getByRole("button", {
			name: "Actions for Packaging work for review",
		});
		actions.focus();
		await userEvent.keyboard("{Enter}");
		const items = await screen.findAllByRole("menuitem");
		await expect(items.map((item) => item.textContent)).toStrictEqual([
			"Edit goal",
			"Mark goal as reached",
			"Remove from focus",
		]);
		await userEvent.keyboard("{ArrowDown}{Enter}");
		await expect(args.onReached).toHaveBeenCalledWith(packagingWithAGoal);
		await waitFor(async () => expect(actions).toHaveFocus());

		await userEvent.click(
			canvas.getByRole("button", { name: `Actions for ${goalInOwnWords.words}` }),
		);
		await userEvent.click(await screen.findByRole("menuitem", { name: "Edit goal" }));
		await expect(args.onWriteGoal).toHaveBeenCalledWith(goalInOwnWords);
	},
});

/** A competency without a goal can only leave the focus. */
export const ActionsWithoutAGoal = meta.story({
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Actions for Testing your changes" }));
		const items = await screen.findAllByRole("menuitem");
		await expect(items.map((item) => item.textContent)).toStrictEqual(["Remove from focus"]);
		await userEvent.click(items[0] ?? document.body);
		await expect(args.onRemove).toHaveBeenCalledWith(testingWithoutAGoal);
	},
});

/** A learning outcome can get a goal from its menu. It is never marked as reached by itself. */
export const ActionsOfALearningOutcome = meta.story({
	play: async ({ args, canvas }) => {
		await userEvent.click(
			canvas.getByRole("button", { name: `Actions for ${failingTestFirst.outcome.name}` }),
		);
		const items = await screen.findAllByRole("menuitem");
		await expect(items.map((item) => item.textContent)).toStrictEqual([
			"Add a goal in your own words",
			"Remove from focus",
		]);
		await userEvent.click(items[0] ?? document.body);
		await expect(args.onWriteGoal).toHaveBeenCalledWith(failingTestFirst);
	},
});

/** Each key that opens a menu, on a button that waits. No menu opens. */
async function expectNoMenuByKeyboard(button: HTMLElement) {
	await expect(button).toHaveAttribute("aria-disabled", "true");
	button.focus();
	await expect(button).toHaveFocus();
	for (const key of ["{Enter}", " ", "{ArrowDown}", "{ArrowUp}"]) {
		await userEvent.keyboard(key);
		await expect(button).toHaveAttribute("aria-expanded", "false");
		await expect(screen.queryByRole("menu")).toBeNull();
		await expect(screen.queryByRole("dialog")).toBeNull();
	}
}

/**
 * While one change is on its way, no other change starts: not in a row, and not from Add to focus.
 * Each menu button stays in the Tab order, so that a keyboard user still finds it, and no key opens
 * its menu.
 */
export const ChangeInFlight = meta.story({
	args: { pending: { id: packagingWithAGoal.id } },
	play: async ({ args, canvas }) => {
		await expect(
			canvas.getByRole("button", { name: "Add a goal for Testing your changes" }),
		).toBeDisabled();
		const add = canvas.getByRole("button", { name: "Add to focus" });
		await userEvent.click(add);
		await expect(screen.queryByRole("dialog")).toBeNull();
		await expectNoMenuByKeyboard(add);
		// The row that changes, and a row that does not.
		await expectNoMenuByKeyboard(
			canvas.getByRole("button", { name: "Actions for Packaging work for review" }),
		);
		await expectNoMenuByKeyboard(
			canvas.getByRole("button", { name: "Actions for Testing your changes" }),
		);
		await expect(args.onChoose).not.toHaveBeenCalled();
		await expect(args.onRemove).not.toHaveBeenCalled();
	},
});

/**
 * The first entry is on its way and no row exists yet. The button in the empty state waits, so the
 * reader cannot choose the same outcome twice.
 */
export const FirstEntryInFlight = meta.story({
	args: { items: [], pending: "adding" },
	play: async ({ args, canvas }) => {
		await expectNoMenuByKeyboard(canvas.getByRole("button", { name: "Add to focus" }));
		await expect(args.onChoose).not.toHaveBeenCalled();
	},
});

/**
 * The reader marks a goal as reached by keyboard. The menu closes, and the row leaves a moment
 * later with the button that had focus. The heading of the section takes the focus.
 */
export const FocusAfterAGoalLeaves = meta.story({
	render: (args) => <WithChanges {...args} />,
	play: async ({ canvas }) => {
		const actions = canvas.getByRole("button", { name: "Actions for Packaging work for review" });
		actions.focus();
		await userEvent.keyboard("{Enter}");
		await screen.findAllByRole("menuitem");
		await userEvent.keyboard("{ArrowDown}{Enter}");
		await waitFor(async () => expect(actions).toHaveFocus());
		await waitFor(async () =>
			expect(canvas.getByRole("heading", { name: "In focus" })).toHaveFocus(),
		);
		await expect(canvas.queryByRole("link", { name: "Packaging work for review" })).toBeNull();
	},
});

/** The first entry replaces the empty state and its button. The heading takes the focus. */
export const FocusAfterTheFirstEntry = meta.story({
	args: { items: [] },
	render: (args) => <WithChanges {...args} />,
	play: async ({ canvas }) => {
		canvas.getByRole("button", { name: "Add to focus" }).focus();
		await userEvent.keyboard("{Enter}");
		await screen.findAllByRole("option");
		await userEvent.keyboard("{ArrowDown}{Enter}");
		await waitFor(async () =>
			expect(canvas.getByRole("heading", { name: "In focus" })).toHaveFocus(),
		);
		await expect(canvas.getByRole("list", { name: "In focus" })).toBeVisible();
	},
});

/**
 * The read of the competencies failed or still loads, so the rows have no counts. The goals stay
 * in view and in use.
 */
export const WithoutTheCounts = meta.story({
	args: { questions: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("list", { name: /by status$/u })).toBeNull();
		await expect(canvas.getByText(/Keep each pull request to one concern/u)).toBeVisible();
		await expect(
			canvas.getByRole("button", { name: "Actions for Packaging work for review" }),
		).toBeEnabled();
	},
});

export const LongGoalOnAPhone = meta.story({
	args: {
		items: [
			{
				...packagingWithAGoal,
				words:
					"Before I open a pull request, I read the whole diff once as the reviewer would, move each change that serves a second intention into a branch of its own, and write in the description what the reader should try first.",
			},
			{
				id: "long-goal",
				startedBy: "PERSON",
				words:
					"Ask for the opinion that is missing before the team decides, also when I am already sure of the answer and the deadline is near.",
			},
		],
	},
	globals: { viewport: { value: "phone390" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});

export const Loading = meta.story({
	args: { items: [], state: { status: "loading" } },
	play: async ({ canvas }) => {
		await waitFor(async () =>
			expect(canvas.getByRole("status")).toHaveTextContent("Loading what you have in focus"),
		);
		await expect(canvas.queryByRole("button", { name: "Add to focus" })).toBeNull();
	},
});

export const LoadFailed = meta.story({
	args: { items: [], state: { status: "error", pending: false, error: null, onRetry: fn() } },
	play: async ({ args: { state }, canvas }) => {
		await expect(canvas.getByText("We could not load what you have in focus")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: /retry/iu }));
		await expect(state.status === "error" && state.onRetry).toHaveBeenCalledOnce();
	},
});

/** After Retry loads the section, focus goes to its heading. */
export const FocusAfterRetry = meta.story({
	render: (args) => (
		<Stateful initial={false}>
			{(loaded, setLoaded) => (
				<InFocus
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
			expect(canvas.getByRole("heading", { name: "In focus" })).toHaveFocus(),
		);
	},
});

export const Dark = meta.story({ globals: { theme: "dark" } });
