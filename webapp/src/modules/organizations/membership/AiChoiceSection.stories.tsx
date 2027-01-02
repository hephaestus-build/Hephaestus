import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import type { MemberAiChoice } from "@/domain/accounts/member-ai-choice";
import { expectNoPageOverflow } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";

import { AiChoiceSection } from "./AiChoiceSection";

const IN_HOUSE = /^In-house /u;
const CLOUD = /^Cloud /u;
const NO_AI = /^No AI /u;

/** The control of AI budgets, which the settings page puts here. */
const OUTSIDE_A_WORKSPACE = <Button>Use it outside a workspace too</Button>;

const meta = preview.meta({
	component: AiChoiceSection,
	parameters: { layout: "centered" },
	args: { pending: false, state: { status: "ready", choice: undefined }, onChoose: fn() },
});

export const Unanswered = meta.story({
	play: async ({ canvas }) => {
		const radios = canvas.getAllByRole("radio");
		await expect(radios).toHaveLength(3);
		for (const name of [IN_HOUSE, CLOUD, NO_AI]) {
			await expect(canvas.getByRole("radio", { name })).not.toBeChecked();
		}
		const group = canvas.getByRole("radiogroup", {
			name: "Which AI can answer your questions and review your work?",
		});
		await expect(group).toHaveAttribute("data-agent-hidden");
		await expect(canvas.getByRole("radio", { name: IN_HOUSE })).toHaveAccessibleName(
			/Only models your organization runs.*your work gets no review/u,
		);
		await expect(canvas.getByRole("radio", { name: CLOUD })).toHaveAccessibleName(
			/a cloud provider that receives your questions and work/u,
		);
		await expect(canvas.getByRole("radio", { name: NO_AI })).toHaveAccessibleName(
			/No answers and no reviews of your work.*still read past feedback/u,
		);
		await expect(canvas.getByText(/can read your commits and comments/u)).toBeVisible();
		await expect(canvas.getByRole("status")).toHaveTextContent("Applies in all your workspaces.");
	},
});

/** A press applies at once. An arrow key only moves, because each choice it passed would count as an answer. */
export const Answered = meta.story({
	args: { state: { status: "ready", choice: "IN_HOUSE_ONLY" } },
	render: (args) => (
		<Stateful<MemberAiChoice> initial="IN_HOUSE_ONLY">
			{(choice, setChoice) => (
				<AiChoiceSection
					{...args}
					state={{ status: "ready", choice }}
					onChoose={(next) => {
						args.onChoose(next);
						setChoice(next);
					}}
				/>
			)}
		</Stateful>
	),
	play: async ({ args, canvas, userEvent }) => {
		const noAi = canvas.getByRole("radio", { name: NO_AI });
		await userEvent.click(canvas.getByRole("radio", { name: CLOUD }));
		await expect(args.onChoose).toHaveBeenLastCalledWith("CLOUD");
		await expect(canvas.getByRole("radio", { name: CLOUD })).toBeChecked();
		await userEvent.keyboard("{ArrowDown}");
		await expect(noAi).toHaveFocus();
		await expect(noAi).not.toBeChecked();
		await expect(args.onChoose).toHaveBeenCalledOnce();
		await userEvent.keyboard(" ");
		await expect(noAi).toBeChecked();
		await expect(args.onChoose).toHaveBeenLastCalledWith("NO_AI");
	},
});

/** Under a saved choice, the one control that extends it to the questions asked outside a workspace. */
export const CoversOwnQuestions = meta.story({
	args: {
		state: { status: "ready", choice: "CLOUD" },
		personalUse: OUTSIDE_A_WORKSPACE,
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("button", { name: "Use it outside a workspace too" }),
		).toBeVisible();
	},
});

/** The saved choice stays checked, and focus stays, until the new one is saved. */
export const Saving = meta.story({
	args: { state: { status: "ready", choice: "CLOUD" }, pending: true },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent("Saving…");
		await userEvent.click(canvas.getByRole("radio", { name: NO_AI }));
		await expect(canvas.getByRole("radio", { name: CLOUD })).toBeChecked();
		await expect(args.onChoose).not.toHaveBeenCalled();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.queryAllByRole("radio")).toHaveLength(0);
		await expect(await canvas.findByText("Loading your AI choice…")).toBeVisible();
	},
});

export const LoadFailed = meta.story({
	args: {
		// A failed read of the choice hides the control too: there is no choice to extend.
		personalUse: OUTSIDE_A_WORKSPACE,
		state: {
			status: "error",
			error: new globalThis.Error("Connection unavailable"),
			pending: false,
			onRetry: fn(),
		},
	},
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.queryAllByRole("radio")).toHaveLength(0);
		await expect(
			canvas.queryByRole("button", { name: "Use it outside a workspace too" }),
		).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(args.state.status === "error" && args.state.onRetry).toHaveBeenCalledOnce();
	},
});

export const Narrow = meta.story({
	args: { state: { status: "ready", choice: "IN_HOUSE_ONLY" } },
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	// The pane of the settings keeps the rows, and the press area of their radio buttons, off its edge.
	decorators: [
		(Story) => (
			<div className="p-4">
				<Story />
			</div>
		),
	],
	play: async ({ canvas }) => {
		// The viewport parameter is applied by the viewport addon and ignored where it is not; at
		// 1440px the overflow assertion below would pass without proving anything.
		await expect(window.innerWidth).toBe(320);
		await expectNoPageOverflow();
		// One column: every choice starts below the one before it.
		const cards = canvas.getAllByRole("radio").map((radio) => radio.getBoundingClientRect());
		for (let index = 1; index < cards.length; index += 1) {
			const above = cards[index - 1];
			const card = cards[index];
			if (!above || !card) {
				throw new Error("Expected three choices");
			}
			await expect(card.top).toBeGreaterThanOrEqual(above.bottom);
			await expect(card.left).toBe(above.left);
		}
	},
});

export const Dark = meta.story({
	globals: { theme: "dark" },
	args: { state: { status: "ready", choice: "CLOUD" } },
});
