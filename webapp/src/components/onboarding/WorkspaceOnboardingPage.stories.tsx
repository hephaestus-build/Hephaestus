import { checkPattern } from "@ui-sdk/core/testing";
import { expect, fn, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import type {
	WorkspaceAiModel,
	WorkspaceOnboarding,
	WorkspaceOnboardingLink,
} from "@/api/types.gen";
import { expectNoPageOverflow } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";
import { expectGenuinelyDisabled } from "@/test/controls";

import {
	type OnboardingSubmission,
	WorkspaceOnboardingPage,
	type WorkspaceOnboardingPageProps,
} from "./WorkspaceOnboardingPage";

const IN_HOUSE = /^In-house /u;
const CLOUD = /^Cloud /u;
const NO_AI = /^No AI /u;

const slack = {
	connectionId: 1,
	displayName: "Slack",
	providerType: "SLACK",
	registrationId: "slack",
	teamName: "Engineering team",
	required: true,
	available: true,
	linked: false,
} satisfies WorkspaceOnboardingLink;
const outline = {
	connectionId: 2,
	displayName: "Outline",
	providerType: "OUTLINE",
	registrationId: "outline",
	required: false,
	available: true,
	linked: false,
} satisfies WorkspaceOnboardingLink;

const allCovered = [
	{
		choice: "IN_HOUSE_ONLY",
		practiceReviewsReady: true,
		conversationReady: true,
		models: [
			{
				name: "Qwen3.5",
				brand: "QWEN",
				connectionPlatform: "LOGOS",
				dataHandlingTier: "IN_HOUSE",
			},
		],
	},
	{
		choice: "CLOUD",
		practiceReviewsReady: true,
		conversationReady: true,
		models: [
			{ name: "GPT-5", brand: "OPENAI", connectionPlatform: "AZURE", dataHandlingTier: "CLOUD" },
		],
	},
] satisfies WorkspaceOnboarding["aiOptions"];

const welcome = {
	workspaceName: "Engineering",
	enabled: true,
	aiChoiceRequired: true,
	needsSetup: true,
	aiOptions: allCovered,
	links: [slack, outline],
} satisfies WorkspaceOnboarding;

const ready = {
	status: "ready",
	data: welcome,
	submission: { status: "idle" },
	onSubmit: fn(),
	onLink: fn(),
	onLeave: fn(),
} satisfies WorkspaceOnboardingPageProps["state"];

/** Equal, unselected choices; saving AI preferences never depends on connecting accounts. */
const meta = preview.meta({
	component: WorkspaceOnboardingPage,
	tags: ["autodocs"],
	parameters: { layout: "fullscreen" },
	args: { state: ready },
	render: (args) => <Harness {...args} />,
});

/**
 * Renders the page over its own `submission` and saved choice. A submit records the choice as
 * saved, or moves to `afterSubmit` when a story wants the write to hang or fail, so "Saving…" and
 * the error alert are reached through a click rather than handed in as a frozen prop that would
 * leave nothing to disable. Only those two fields are patched; every callback still reaches the
 * spy in `args`.
 */
function Harness({
	afterSubmit,
	afterLeave,
	...args
}: WorkspaceOnboardingPageProps & {
	afterSubmit?: OnboardingSubmission;
	afterLeave?: OnboardingSubmission;
}) {
	const { state } = args;
	if (state.status !== "ready") {
		return <WorkspaceOnboardingPage {...args} />;
	}
	return (
		<Stateful initial={{ submission: state.submission, aiChoice: state.data.aiChoice }}>
			{({ submission, aiChoice }, setValue) => (
				<WorkspaceOnboardingPage
					{...args}
					state={{
						...state,
						data: { ...state.data, aiChoice },
						submission,
						onSubmit: (choice) => {
							state.onSubmit(choice);
							setValue(
								afterSubmit
									? { submission: afterSubmit, aiChoice }
									: { submission: { status: "idle" }, aiChoice: choice },
							);
						},
						onLeave: () => {
							state.onLeave();
							if (afterLeave) {
								setValue({ submission: afterLeave, aiChoice });
							}
						},
					}}
				/>
			)}
		</Stateful>
	);
}

function readyArgs(args: WorkspaceOnboardingPageProps) {
	if (args.state.status !== "ready") {
		throw new Error("Expected the ready state");
	}
	return args.state;
}

export const Default = meta.story({
	play: async ({ canvas }) => {
		const radios = canvas.getAllByRole("radio");
		await expect(radios).toHaveLength(3);
		await expect(canvas.getByRole("radio", { name: IN_HOUSE })).toBe(radios[0]);
		await expect(canvas.getByRole("radio", { name: CLOUD })).toBe(radios[1]);
		await expect(canvas.getByRole("radio", { name: NO_AI })).toBe(radios[2]);
		const submit = canvas.getByRole("button", { name: "Save AI choice" });
		await expect(submit).toBeEnabled();
		await expect(submit).toHaveAttribute("data-agent-hidden");
		await expect(submit).toHaveAccessibleDescription("Choose an answer to continue.");
		await expect(canvas.queryByRole("button", { name: "From your team" })).toBeNull();
		const [first, second, third] = radios.map((radio) => radio.getBoundingClientRect());
		if (!first || !second || !third) {
			throw new Error("Expected three cards");
		}
		await expect(first.top).toBe(second.top);
		await expect(second.top).toBe(third.top);
		for (const dimension of ["AI help", "Models", "Sent to"]) {
			const rows = canvas.getAllByText(dimension);
			await expect(rows).toHaveLength(3);
			await expect(rows[0]?.getBoundingClientRect().top).toBe(rows[1]?.getBoundingClientRect().top);
			await expect(rows[1]?.getBoundingClientRect().top).toBe(rows[2]?.getBoundingClientRect().top);
		}
		// An answer permits models; it does not make one stronger or faster.
		await expect(canvas.queryByText("Speed")).toBeNull();
		for (const radio of radios) {
			await expect(radio).not.toHaveAccessibleName(/smaller|strongest|faster|slower|capacity/iu);
		}
	},
});

export const RequiredChoice = meta.story({
	args: { state: { ...ready, data: { ...welcome, links: [] }, onSubmit: fn() } },
	play: async ({ args, canvas, userEvent }) => {
		const group = canvas.getByRole("radiogroup", { name: "Which AI may handle your work?" });
		const save = canvas.getByRole("button", { name: "Save AI choice" });
		const message = "Choose an AI option before saving.";
		await expect(canvas.queryByText(message)).toBeNull();
		await userEvent.click(save);
		await expect(canvas.getByText(message)).toBeVisible();
		await expect(group).toHaveAccessibleDescription(expect.stringContaining(message));
		await expect(group).toHaveAttribute("aria-invalid", "true");
		await expect(readyArgs(args).onSubmit).not.toHaveBeenCalled();

		const first = canvas.getByRole("radio", { name: IN_HOUSE });
		await expect(first).toHaveFocus();
		await userEvent.keyboard(" ");
		await expect(first).toBeChecked();
		await waitFor(async () => expect(canvas.queryByText(message)).toBeNull());
		await expect(group).not.toHaveAttribute("aria-invalid");
		await userEvent.tab();
		await expect(save).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(readyArgs(args).onSubmit).toHaveBeenCalledWith("IN_HOUSE_ONLY");
	},
});

export const FirstVisit = meta.story({
	play: async ({ canvas }) => {
		for (const name of [IN_HOUSE, CLOUD, CLOUD, NO_AI]) {
			await expect(canvas.getByRole("radio", { name })).not.toBeChecked();
		}
		await expect(canvas.getByRole("heading", { level: 1, name: "Your AI choice" })).toBeVisible();
		canvas.getByText("Hephaestus says:");
		await expect(
			canvas.getByText("Compare the three below. Any answer is fine, including none."),
		).toBeVisible();
		await expect(canvas.getByRole("heading", { name: /Connect your accounts/u })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Skip for now" })).toBeEnabled();
	},
});

export const AnswerAndContinue = meta.story({
	args: { state: { ...ready, data: { ...welcome, links: [] } } },
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("radio", { name: CLOUD }));
		await expect(canvas.getByRole("radio", { name: CLOUD })).toBeChecked();
		const models = canvas.getByRole("region", { name: "Cloud models in Engineering" });
		await expect(models).toHaveTextContent("GPT-5");
		await expect(models).toHaveTextContent("OpenAI");
		await expect(within(models).getByText("Cloud")).toBeVisible();
		await expect(
			canvas.getByText("Select Save AI choice to apply your choice in every workspace."),
		).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Save AI choice" })).toBeEnabled();
		await userEvent.click(canvas.getByRole("button", { name: "Save AI choice" }));
		await expect(readyArgs(args).onSubmit).toHaveBeenCalledWith("CLOUD");
	},
});

export const NoAi = meta.story({
	args: { state: { ...ready, data: { ...welcome, links: [] } } },
	play: async ({ canvas, userEvent, args }) => {
		await expect(canvas.getByRole("radio", { name: NO_AI })).toHaveAccessibleName(
			/No AI.*Hephaestus without AI.*No new AI requests.*Sent to Nowhere/u,
		);
		await expect(canvas.queryByRole("region", { name: /models in Engineering/u })).toBeNull();
		await userEvent.click(canvas.getByRole("radio", { name: NO_AI }));
		await userEvent.click(canvas.getByRole("button", { name: "Save AI choice" }));
		await expect(readyArgs(args).onSubmit).toHaveBeenCalledWith("NO_AI");
	},
});

export const WorkspaceModels = meta.story({
	args: {
		state: {
			...ready,
			data: {
				...welcome,
				links: [],
				aiChoice: "CLOUD",
				aiOptions: [
					{
						choice: "IN_HOUSE_ONLY",
						practiceReviewsReady: true,
						conversationReady: true,
						models: [
							{
								name: "Qwen3",
								brand: "QWEN",
								connectionPlatform: "LOGOS",
								dataHandlingTier: "IN_HOUSE",
							},
						],
					},
					{
						choice: "CLOUD",
						practiceReviewsReady: true,
						conversationReady: true,
						models: [
							{
								name: "Qwen3",
								brand: "QWEN",
								connectionPlatform: "LOGOS",
								dataHandlingTier: "IN_HOUSE",
							},
							{
								name: "gpt-6-luna",
								brand: "OPENAI",
								connectionPlatform: "AZURE",
								dataHandlingTier: "CLOUD",
							},
							{ name: "Team model", dataHandlingTier: "IN_HOUSE" },
						],
					},
				],
			},
		},
	},
	play: async ({ canvas }) => {
		const models = canvas.getByRole("region", { name: "Cloud models in Engineering" });
		await expect(models).toHaveTextContent("Qwen3");
		await expect(models).toHaveTextContent("gpt-6-luna");
		await expect(models).toHaveTextContent("OpenAI · through Microsoft Azure");
		await expect(models).toHaveTextContent("Team model");
		await expect(models.querySelectorAll("img")).toHaveLength(4);
		const cloud = canvas.getByRole("radio", { name: CLOUD });
		// The card leads with the model a cloud request reaches first, not the first one listed.
		await expect(cloud).toHaveAccessibleName(/gpt-6-luna through Microsoft Azure \+2 more models/u);
		const model = cloud.querySelector('[data-slot="ai-choice-model"]');
		await expect(model?.querySelectorAll("img")).toHaveLength(2);
		const inHouse = canvas.getByRole("radio", { name: IN_HOUSE });
		await expect(inHouse).toHaveAccessibleName(/Qwen3 through Logos/u);
	},
});

const SHARED_IN_HOUSE_MODEL = {
	name: "Qwen3.5",
	brand: "QWEN",
	connectionPlatform: "LOGOS",
	dataHandlingTier: "IN_HOUSE",
} satisfies WorkspaceAiModel;

/**
 * Both answers that permit AI can reach the same in-house model: an answer sets which models may
 * handle your work, not which one runs. The two cards differ only in what each answer permits.
 */
export const SameModelUnderBothAnswers = meta.story({
	args: {
		state: {
			...ready,
			data: {
				...welcome,
				links: [],
				aiOptions: [
					{
						choice: "IN_HOUSE_ONLY",
						practiceReviewsReady: true,
						conversationReady: true,
						models: [SHARED_IN_HOUSE_MODEL],
					},
					{
						choice: "CLOUD",
						practiceReviewsReady: true,
						conversationReady: true,
						models: [SHARED_IN_HOUSE_MODEL],
					},
				],
			},
		},
	},
	play: async ({ canvas, userEvent }) => {
		const inHouse = canvas.getByRole("radio", { name: IN_HOUSE });
		const cloud = canvas.getByRole("radio", { name: CLOUD });
		for (const radio of [inHouse, cloud]) {
			await expect(radio).toHaveAccessibleName(/Qwen3\.5 through Logos/u);
		}
		await expect(inHouse).toHaveAccessibleName(
			/Models Only in-house models Sent to Only your organization/u,
		);
		await expect(cloud).toHaveAccessibleName(
			/Models In-house and cloud models Sent to Your organization or a cloud provider/u,
		);
		await userEvent.click(cloud);
		const models = canvas.getByRole("region", { name: "Cloud models in Engineering" });
		await expect(models).toHaveTextContent("Qwen3.5");
		// The admin's declaration still says where this model runs, whichever answer reaches it.
		await expect(within(models).getByText("In-house")).toBeVisible();
	},
});

export const ProviderOperatedLogos = meta.story({
	args: {
		state: {
			...ready,
			data: {
				...welcome,
				links: [],
				aiChoice: "CLOUD",
				aiOptions: [
					{
						choice: "IN_HOUSE_ONLY",
						practiceReviewsReady: false,
						conversationReady: false,
						models: [],
					},
					{
						choice: "CLOUD",
						practiceReviewsReady: true,
						conversationReady: true,
						models: [
							{
								name: "Qwen3",
								brand: "QWEN",
								connectionPlatform: "LOGOS",
								dataHandlingTier: "CLOUD",
							},
						],
					},
				],
			},
		},
	},
	play: async ({ canvas }) => {
		const models = canvas.getByRole("region", { name: "Cloud models in Engineering" });
		await expect(models).toHaveTextContent("Qwen3");
		await expect(models).toHaveTextContent("through Logos");
		// Logos is where the requests go; the admin's declaration, not the mark, makes it cloud.
		await expect(within(models).getByText("Cloud")).toBeVisible();
	},
});

export const KeyboardOnly = meta.story({
	args: { state: { ...ready, data: { ...welcome, links: [] } } },
	play: async ({ canvas, userEvent, args }) => {
		canvas.getByRole("radio", { name: IN_HOUSE }).focus();
		await userEvent.keyboard("{ArrowRight}");
		await expect(canvas.getByRole("radio", { name: CLOUD })).toBeChecked();
		await userEvent.keyboard("{ArrowRight}");
		await expect(canvas.getByRole("radio", { name: NO_AI })).toBeChecked();
		await userEvent.keyboard("{Enter}");
		await expect(readyArgs(args).onSubmit).toHaveBeenCalledWith("NO_AI");
	},
});

export const RightToLeft = meta.story({
	args: { state: { ...ready, data: { ...welcome, links: [] } } },
	decorators: [
		(Story) => (
			<div dir="rtl">
				<Story />
			</div>
		),
	],
	play: async ({ canvas, userEvent }) => {
		const group = canvas.getByRole("radiogroup", { name: "Which AI may handle your work?" });
		await expect(group).toHaveAttribute("data-agent-hidden");
		const inHouse = canvas.getByRole("radio", { name: IN_HOUSE });
		const cloud = canvas.getByRole("radio", { name: CLOUD });
		await expect(inHouse.getBoundingClientRect().left).toBeGreaterThan(
			cloud.getBoundingClientRect().left,
		);
		inHouse.focus();
		await userEvent.keyboard("{ArrowLeft}");
		await expect(cloud).toHaveFocus();
		await expect(cloud).toBeChecked();
		await userEvent.keyboard("{ArrowRight}");
		await expect(inHouse).toHaveFocus();
		await expect(inHouse).toBeChecked();
		await checkPattern(group, "radio-group");
	},
});

export const RequiredLinkOpen = meta.story({
	args: { state: { ...ready, data: { ...welcome, aiChoice: "IN_HOUSE_ONLY" } } },
	play: async ({ canvas, userEvent, args }) => {
		const submit = canvas.getByRole("button", { name: "Save AI choice" });
		await expectGenuinelyDisabled(submit);
		await expect(submit).toHaveAccessibleDescription("Connect Slack to finish setup.");
		await expect(
			canvas.getByText(
				"Your AI choice is set and holds in all your workspaces. Connect Slack and you’re in.",
			),
		).toBeVisible();
		await userEvent.click(canvas.getByRole("radio", { name: CLOUD }));
		await expect(canvas.getByRole("button", { name: "Save and connect Slack" })).toHaveTextContent(
			"Save and connect",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Save and connect Slack" }));
		await expect(readyArgs(args).onLink).toHaveBeenCalledWith("slack", "CLOUD");
	},
});

export const RequiredLinkBroken = meta.story({
	args: {
		state: {
			...ready,
			data: { ...welcome, aiChoice: "NO_AI", links: [{ ...slack, available: false }, outline] },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Save AI choice" })).toBeEnabled();
		await expect(canvas.getByText(/You can continue without it/u)).toBeVisible();
		const connect = canvas.getByRole("button", { name: "Connect Slack" });
		await expectGenuinelyDisabled(connect);
		await expect(connect).toHaveAccessibleDescription(
			"Unavailable right now for Engineering team. You can continue without it.",
		);
	},
});

export const OptionalLinksOnly = meta.story({
	args: {
		state: {
			...ready,
			data: {
				...welcome,
				aiChoice: "IN_HOUSE_ONLY",
				links: [{ ...slack, required: false }, outline],
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Save AI choice" })).toBeEnabled();
		await expect(
			canvas.getByText("Optional. You can do this later from User settings."),
		).toBeVisible();
	},
});

export const NoLinks = meta.story({
	args: { state: { ...ready, data: { ...welcome, links: [] } } },
});

export const OptionUncovered = meta.story({
	args: {
		state: {
			...ready,
			data: {
				...welcome,
				aiOptions: [
					{
						choice: "IN_HOUSE_ONLY",
						practiceReviewsReady: false,
						conversationReady: false,
						models: [],
					},
					{ choice: "CLOUD", practiceReviewsReady: true, conversationReady: true, models: [] },
				],
				links: [],
			},
		},
	},
	play: async ({ canvas, userEvent, args }) => {
		const inHouse = canvas.getByRole("radio", { name: IN_HOUSE });
		await expect(inHouse).toHaveAccessibleName(/Not set up in Engineering yet/u);
		await expect(canvas.queryByText(/has nothing set up for this choice yet/u)).toBeNull();
		await expect(inHouse).not.toHaveAttribute("aria-disabled");
		await userEvent.click(inHouse);
		await expect(inHouse).toBeChecked();
		await expect(
			canvas.getByText(
				"Engineering has nothing set up for this choice yet. You get no AI here until a workspace owner adds a model that fits. Your choice still counts.",
			),
		).toBeVisible();
		await expect(
			canvas.getByText(
				"That is not set up here yet. Nothing switches you elsewhere. Select Save AI choice to apply your choice in every workspace.",
			),
		).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Save AI choice" })).toBeEnabled();
		await userEvent.click(canvas.getByRole("button", { name: "Save AI choice" }));
		await expect(readyArgs(args).onSubmit).toHaveBeenCalledWith("IN_HOUSE_ONLY");
	},
});

export const ConversationNotCovered = meta.story({
	args: {
		state: {
			...ready,
			data: {
				...welcome,
				aiChoice: "IN_HOUSE_ONLY",
				aiOptions: [
					{
						choice: "IN_HOUSE_ONLY",
						practiceReviewsReady: true,
						conversationReady: false,
						models: [],
					},
					{ choice: "CLOUD", practiceReviewsReady: false, conversationReady: true, models: [] },
				],
			},
		},
	},
	play: async ({ canvas, userEvent }) => {
		await expect(
			canvas.getByText(
				"Part of your choice is not set up here yet. Nothing switches you anywhere else.",
			),
		).toBeVisible();
		await expect(
			canvas.getByText(
				"Practice reviews run in Engineering for this choice. Ask Hephaestus is not set up here yet.",
			),
		).toBeVisible();
		await userEvent.click(canvas.getByRole("radio", { name: CLOUD }));
		await expect(
			canvas.getByText(
				"Ask Hephaestus works in Engineering for this choice. Practice reviews are not set up here yet.",
			),
		).toBeVisible();
	},
});

/**
 * Only practice reviews have a model here: the page speaks for itself instead of Hephaestus, and no card
 * promises Hephaestus in this workspace. The answer still holds in every workspace.
 */
export const PracticeReviewsOnly = meta.story({
	args: {
		state: {
			...ready,
			data: {
				...welcome,
				links: [],
				aiOptions: allCovered.map((option) => ({ ...option, conversationReady: false })),
			},
		},
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.queryByText("Hephaestus says:")).toBeNull();
		await expect(
			canvas.getByText(
				"Before you start in Engineering, one question. Your answer controls future AI requests across all your workspaces.",
			),
		).toBeVisible();
		await expect(canvas.queryByText(/Hephaestus talks it through with you/u)).toBeNull();
		canvas.getByText(/Hephaestus can review your work against your team’s practices where set up/u);
		const inHouse = canvas.getByRole("radio", { name: IN_HOUSE });
		await expect(inHouse).toHaveAccessibleName(/AI help Practice feedback/u);
		await expect(inHouse).not.toHaveAccessibleName(/Feedback and Hephaestus/u);
		await expect(canvas.getByRole("radio", { name: NO_AI })).toHaveAccessibleName(
			/AI help No new AI requests Models/u,
		);
		const narration = canvas.getByText(
			"Compare the three below. Any answer is fine, including none.",
		);
		await expect(narration).toHaveAttribute("aria-live", "polite");
		await userEvent.click(inHouse);
		await expect(narration).toHaveTextContent(
			"Select Save AI choice to apply your choice in every workspace.",
		);
		await expect(
			canvas.getByText(
				"Practice reviews run in Engineering for this choice. Ask Hephaestus is not set up here yet.",
			),
		).toBeVisible();
	},
});

export const NothingSetUp = meta.story({
	args: {
		state: {
			...ready,
			data: {
				...welcome,
				links: [],
				aiOptions: allCovered.map((option) => ({
					...option,
					practiceReviewsReady: false,
					conversationReady: false,
					models: [],
				})),
			},
		},
	},
	play: async ({ canvas }) => {
		canvas.getByText(/Hephaestus can review your work against your team’s practices where set up/u);
		await expect(canvas.queryByText("Hephaestus says:")).toBeNull();
	},
});

export const SavedChoiceUncovered = meta.story({
	args: {
		state: {
			...ready,
			data: {
				...welcome,
				needsSetup: false,
				aiChoice: "CLOUD",
				aiOptions: [
					{
						choice: "IN_HOUSE_ONLY",
						practiceReviewsReady: true,
						conversationReady: true,
						models: [],
					},
					{ choice: "CLOUD", practiceReviewsReady: false, conversationReady: false, models: [] },
				],
				links: [],
			},
		},
	},
	play: async ({ canvas, userEvent }) => {
		await expect(
			canvas.getByText("Your choice is not set up here yet. Nothing switches you anywhere else."),
		).toBeVisible();
		await expect(canvas.getByRole("radio", { name: CLOUD })).toBeChecked();
		await expectGenuinelyDisabled(canvas.getByRole("button", { name: "Save AI choice" }));
		await userEvent.click(canvas.getByRole("radio", { name: NO_AI }));
		await expect(canvas.getByRole("button", { name: "Save AI choice" })).toBeEnabled();
	},
});

export const ReturnVisit = meta.story({
	args: {
		state: {
			...ready,
			data: {
				...welcome,
				needsSetup: false,
				aiChoice: "IN_HOUSE_ONLY",
				links: [{ ...slack, linked: true }, outline],
			},
		},
	},
	play: async ({ canvas, userEvent, args }) => {
		await expect(canvas.getByRole("heading", { level: 1, name: "Your AI choice" })).toBeVisible();
		await expect(
			canvas.getByText("You chose In-house. Change it whenever you like."),
		).toBeVisible();
		const save = canvas.getByRole("button", { name: "Save AI choice" });
		await expectGenuinelyDisabled(save);
		await expect(save).toHaveAccessibleDescription(
			"Applies in all your workspaces. You can change your answer at any time.",
		);
		await userEvent.click(canvas.getByRole("radio", { name: CLOUD }));
		await expect(
			canvas.getByText(
				"Save to apply your new choice in every workspace. Requests already sent cannot be recalled.",
			),
		).toBeVisible();
		await userEvent.click(canvas.getByRole("radio", { name: IN_HOUSE }));
		await userEvent.click(canvas.getByRole("button", { name: "Back to workspace" }));
		await expect(readyArgs(args).onLeave).toHaveBeenCalledOnce();
		await expect(readyArgs(args).onSubmit).not.toHaveBeenCalled();
	},
});

/**
 * A member who skipped setup can still withdraw from AI: a return visit writes the answer alone and
 * never finishes setup, so an account the workspace requires does not gate Save.
 */
export const ReturnVisitRequiredLinkOpen = meta.story({
	args: {
		state: {
			...ready,
			data: { ...welcome, needsSetup: false, aiChoice: "IN_HOUSE_ONLY" },
		},
	},
	play: async ({ canvas, userEvent, args }) => {
		const save = canvas.getByRole("button", { name: "Save AI choice" });
		await expectGenuinelyDisabled(save);
		await expect(save).toHaveAccessibleDescription(
			"Applies in all your workspaces. You can change your answer at any time.",
		);
		await expect(canvas.getByRole("button", { name: "Connect Slack" })).toBeEnabled();
		await userEvent.click(canvas.getByRole("radio", { name: NO_AI }));
		await expect(
			canvas.getByText(
				"Save to apply your new choice in every workspace. Requests already sent cannot be recalled.",
			),
		).toBeVisible();
		await expect(save).toBeEnabled();
		await expect(save).not.toHaveAccessibleDescription(/finish setup/u);
		await userEvent.click(save);
		await expect(readyArgs(args).onSubmit).toHaveBeenCalledWith("NO_AI");
	},
});

export const OAuthReturn = meta.story({
	args: {
		focus: "accounts",
		state: { ...ready, data: { ...welcome, aiChoice: "IN_HOUSE_ONLY" } },
	},
	play: async ({ canvas }) => {
		await waitFor(async () =>
			expect(canvas.getByRole("region", { name: /Connect your accounts/u })).toHaveFocus(),
		);
	},
});

/**
 * The round-trip that connected the last required account: the server now reports nothing owed, so
 * the page is a return visit and Hephaestus names the exit instead of leaving a disabled Save as the
 * only visible control.
 */
export const OAuthReturnDone = meta.story({
	args: {
		focus: "accounts",
		state: {
			...ready,
			data: {
				...welcome,
				needsSetup: false,
				aiChoice: "IN_HOUSE_ONLY",
				links: [{ ...slack, linked: true }, outline],
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				"Your accounts are connected. Head back to your workspace whenever you’re ready.",
			),
		).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Back to workspace" })).toBeEnabled();
		await expectGenuinelyDisabled(canvas.getByRole("button", { name: "Save AI choice" }));
	},
});

/**
 * A member who answered in another workspace is never asked again: the saved answer is checked,
 * Hephaestus says it holds here, and only this workspace's required account link stands between them
 * and the workspace.
 */
export const AnsweredElsewhere = meta.story({
	args: { state: { ...ready, data: { ...welcome, aiChoice: "CLOUD", links: [slack] } } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("radio", { name: CLOUD })).toBeChecked();
		await expect(
			canvas.getByText(
				"Your AI choice is set and holds in all your workspaces. Connect Slack and you’re in.",
			),
		).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Connect Slack" })).toBeEnabled();
		await expect(canvas.getByRole("button", { name: "Skip for now" })).toHaveAccessibleDescription(
			"Skipping does not save an answer selected above. Your saved choice (Cloud) stays in effect.",
		);
	},
});

export const Saving = meta.story({
	args: { state: { ...ready, data: { ...welcome, links: [] } } },
	render: (args) => <Harness {...args} afterSubmit={{ status: "saving", action: "save" }} />,
	play: async ({ canvas, userEvent }) => {
		const noAi = canvas.getByRole("radio", { name: NO_AI });
		await userEvent.click(noAi);
		await userEvent.click(canvas.getByRole("button", { name: "Save AI choice" }));
		await expect(canvas.getByRole("button", { name: "Saving…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		for (const radio of canvas.getAllByRole("radio")) {
			await expect(radio).toBeVisible();
			await expect(radio).toHaveAttribute("aria-disabled", "true");
			await expect(radio).toHaveAttribute("tabindex", "-1");
		}
		await expect(noAi).toBeChecked();
		await expectGenuinelyDisabled(canvas.getByRole("button", { name: "Skip for now" }));
	},
});

export const SaveFailed = meta.story({
	args: { state: { ...ready, data: { ...welcome, links: [] } } },
	render: (args) => (
		<Harness
			{...args}
			afterSubmit={{
				status: "error",
				action: "save",
				message: "Your choice could not be saved.",
			}}
		/>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("radio", { name: CLOUD }));
		await userEvent.click(canvas.getByRole("button", { name: "Save AI choice" }));
		const alert = canvas.getByRole("alert");
		await expect(alert).toHaveTextContent("We could not save your AI choice");
		await expect(alert).toHaveTextContent("Your choice could not be saved.");
		await waitFor(async () => expect(alert).toHaveFocus());
		await expect(canvas.getByRole("radio", { name: CLOUD })).toBeChecked();
	},
});

export const SkipFailed = meta.story({
	render: (args) => (
		<Harness
			{...args}
			afterLeave={{
				status: "error",
				action: "continue",
				message: "Your setup could not be dismissed. Try again.",
			}}
		/>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Skip for now" }));
		await expect(canvas.getByRole("alert")).toHaveTextContent(
			"We could not continue to your workspace",
		);
	},
});

export const RefreshFailed = meta.story({
	args: {
		state: {
			...ready,
			data: { ...welcome, aiChoice: "NO_AI" },
			refresh: { pending: false, status: "error", error: new Error("Unavailable"), onRetry: fn() },
		},
	},
	play: async ({ canvas, userEvent, args }) => {
		await expect(canvas.getByText("We could not refresh your setup")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		const { refresh } = readyArgs(args);
		if (refresh?.status !== "error") {
			throw new Error("Expected a retryable refresh error");
		}
		await expect(refresh.onRetry).toHaveBeenCalledOnce();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1, name: "Your AI choice" })).toBeVisible();
		await expect(canvas.getByText("Loading your setup…")).toBeVisible();
		// Whether Hephaestus is set up here is not known yet, so the page does not speak as Hephaestus.
		await expect(canvas.queryByText("Hephaestus says:")).toBeNull();
	},
});

export const LoadFailed = meta.story({
	args: {
		state: {
			pending: false,
			status: "error",
			error: new Error("Unavailable"),
			onRetry: fn(),
			onLeave: fn(),
		},
	},
	play: async ({ canvas, userEvent, args }) => {
		await expect(canvas.getByText("Your setup did not load.")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		if (args.state.status !== "error") {
			throw new Error("Expected the retryable error state");
		}
		await expect(args.state.onRetry).toHaveBeenCalledOnce();
		await expect(canvas.getByRole("button", { name: "Back to workspace" })).toBeEnabled();
	},
});

export const Narrow = meta.story({
	args: {
		state: {
			...ready,
			data: {
				...welcome,
				workspaceName: "International engineering collaboration",
				links: [
					{
						...slack,
						displayName: "Engineering and product collaboration",
						teamName: "Platform, developer experience and internal tooling group",
					},
					outline,
				],
			},
		},
	},
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, userEvent }) => {
		// The viewport parameter is applied by the viewport addon and ignored where it is not; at
		// 1440px the overflow assertion below would pass without proving anything.
		await expect(window.innerWidth).toBe(320);
		await expectNoPageOverflow();
		const cards = canvas.getAllByRole("radio").map((radio) => radio.getBoundingClientRect());
		for (let index = 1; index < cards.length; index += 1) {
			const above = cards[index - 1];
			const card = cards[index];
			if (!above || !card) {
				throw new Error("Expected three cards");
			}
			await expect(card.top).toBeGreaterThanOrEqual(above.bottom);
			await expect(card.left).toBe(above.left);
		}
		await userEvent.click(canvas.getByRole("radio", { name: CLOUD }));
		await expect(
			canvas.getByRole("region", { name: /models in International engineering collaboration/u }),
		).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const Dark = meta.story({
	globals: { theme: "dark" },
	args: {
		state: {
			...ready,
			data: {
				...welcome,
				aiChoice: "IN_HOUSE_ONLY",
				links: [{ ...slack, linked: true }, outline],
			},
		},
	},
});

export const SaveNoAiBeforeConnecting = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("radio", { name: NO_AI }));
		await expect(readyArgs(args).onSubmit).not.toHaveBeenCalled();
		await userEvent.click(canvas.getByRole("button", { name: "Save AI choice" }));
		await expect(readyArgs(args).onSubmit).toHaveBeenCalledWith("NO_AI");
		await expect(canvas.getByRole("radio", { name: NO_AI })).toBeChecked();
		await expect(canvas.getByRole("button", { name: "Save AI choice" })).toBeDisabled();
		await expect(canvas.getByRole("button", { name: "Connect Slack" })).toBeEnabled();
		await expect(canvas.getByRole("button", { name: "Skip for now" })).toHaveAccessibleDescription(
			"Skipping does not save an answer selected above. Your saved choice (No AI) stays in effect.",
		);
	},
});

export const SkipWithoutSaving = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("radio", { name: CLOUD }));
		const skip = canvas.getByRole("button", { name: "Skip for now" });
		await expect(skip).toHaveAccessibleDescription(
			"Skipping does not save an answer selected above. This workspace cannot use AI for you until you save an answer.",
		);
		await userEvent.click(skip);
		await expect(readyArgs(args).onSubmit).not.toHaveBeenCalled();
		await expect(readyArgs(args).onLeave).toHaveBeenCalledOnce();
	},
});

export const OptionalChoiceSkipped = meta.story({
	args: {
		state: { ...ready, data: { ...welcome, aiChoiceRequired: false, links: [] } },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Skip for now" })).toHaveAccessibleDescription(
			"Skipping does not save an answer selected above. Without an answer, a workspace that does not require one may use a model that does not say how it handles data.",
		);
	},
});
