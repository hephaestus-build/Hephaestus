import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { storyLink } from "@/domain/learning/competency-examples";
import { expectNoPageOverflow } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";

import { InFocus } from "./InFocus";
import {
	focusChoices,
	focusItems,
	goalWithoutACompetency,
	goalsLink,
	packagingWithAGoal,
	testingWithoutAGoal,
} from "./profile-examples";

const meta = preview.meta({
	component: InFocus,
	parameters: { layout: "padded" },
	args: {
		items: focusItems,
		choices: focusChoices,
		competencyLink: storyLink,
		goalsLink,
		onChoose: fn(),
		onWriteGoal: fn(),
		onReached: fn(),
		onRemove: fn(),
		state: { status: "ready" },
	},
	argTypes: {
		state: { control: false },
		competencyLink: { control: false },
		goalsLink: { control: false },
	},
});

/** A competency with a goal, a competency without one, and a goal that names no competency. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		// The rows themselves: a row holds a list of its own, with the counts by status.
		const [withGoal, withoutGoal, goalOnly] = [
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
		await expect(within(withoutGoal ?? document.body).getByText(/No goal yet/u)).toBeVisible();
		await expect(
			within(goalOnly ?? document.body).getByText("Hephaestus wrote this after you agreed."),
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
		await expect(canvas.getByText("Nothing in focus yet")).toBeVisible();
		await expect(canvas.getAllByRole("button", { name: "Add to focus" })).toHaveLength(1);
		await userEvent.click(canvas.getByRole("button", { name: "Add to focus" }));
		await userEvent.click(
			await screen.findByRole("menuitem", { name: "Acting on review feedback" }),
		);
		await expect(args.onChoose).toHaveBeenCalledWith("acting-on-review-feedback");
	},
});

/** The menu offers the competencies that are not in focus, and a goal in the reader's own words. */
export const AddAGoalInYourOwnWords = meta.story({
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Add to focus" }));
		await expect(await screen.findAllByRole("menuitem")).toHaveLength(3);
		await expect(screen.queryByRole("menuitem", { name: "Packaging work for review" })).toBeNull();
		await userEvent.click(screen.getByRole("menuitem", { name: "A goal in your own words" }));
		await expect(args.onWriteGoal).toHaveBeenCalledWith();
	},
});

/** With every competency in focus, the menu still offers a goal. */
export const EveryCompetencyInFocus = meta.story({
	args: { choices: [] },
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Add to focus" }));
		await expect(await screen.findAllByRole("menuitem")).toHaveLength(1);
	},
});

export const AddAGoalForACompetency = meta.story({
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Add a goal" }));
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
			canvas.getByRole("button", { name: `Actions for ${goalWithoutACompetency.words}` }),
		);
		await userEvent.click(await screen.findByRole("menuitem", { name: "Edit goal" }));
		await expect(args.onWriteGoal).toHaveBeenCalledWith(goalWithoutACompetency);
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

/** While one change is on its way, no other change starts. */
export const ChangeInFlight = meta.story({
	args: { pendingId: packagingWithAGoal.id },
	play: async ({ canvas }) => {
		// The menu button stays in the Tab order, so that a keyboard user still finds it.
		await expect(
			canvas.getByRole("button", { name: "Actions for Testing your changes" }),
		).toHaveAttribute("aria-disabled", "true");
		await expect(canvas.getByRole("button", { name: "Add a goal" })).toBeDisabled();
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
