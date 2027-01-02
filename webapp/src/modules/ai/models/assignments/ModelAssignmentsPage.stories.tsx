import type { StoryContext } from "@storybook/react-vite";
import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import type { ModelAssignment, AvailableLlmModel } from "@/api/types.gen";
import { DATA_HANDLING_DEFS } from "@/domain/learning/data-handling-defs";
import {
	PURPOSE_STATUS_DEFS,
	type PurposeStatus,
} from "@/modules/ai/models/assignments/purpose-status-defs";
import { WorkspaceLlmProviderPanel } from "@/modules/ai/models/WorkspaceLlmProviderPanel";
import { withStandardPage } from "@/stories/decorators";
import { expectControlOnScreen, expectNoPageOverflow } from "@/stories/reflow";

import { mockAvailableModels, servedAlone } from "./fixtures";
import { ModelAssignmentsPage, bindingTargetKey } from "./ModelAssignmentsPage";

type Scope = StoryContext["canvas"];

const UNDECLARED_ROW = DATA_HANDLING_DEFS.UNDECLARED.label;

function trigger(canvas: Scope, title: string): HTMLElement {
	return canvas.getByRole("button", { name: new RegExp(`^${title}`, "u") });
}

async function openPurpose(canvas: Scope, title: string): Promise<Scope> {
	const button = trigger(canvas, title);
	if (button.getAttribute("aria-expanded") !== "true") {
		await userEvent.click(button);
	}
	return within(await canvas.findByRole("region", { name: title }));
}

function row(purpose: Scope, title: string): Scope {
	return within(purpose.getByRole("group", { name: title }));
}

const saveButton = (purpose: Scope) => purpose.getByRole("button", { name: /^Save changes/u });

async function openAdvanced(rowScope: Scope) {
	await userEvent.click(rowScope.getByRole("button", { name: /^Advanced/u }));
}

function modelDeclaredAs(tier: AvailableLlmModel["dataHandlingTier"]): AvailableLlmModel {
	const model = mockAvailableModels.find((candidate) => candidate.dataHandlingTier === tier);
	if (!model) {
		throw new Error(`No shared fixture is declared as ${tier}`);
	}
	return model;
}

const inHouseModel = modelDeclaredAs("IN_HOUSE");
const cloudModel = modelDeclaredAs("CLOUD");
const undeclaredModel = modelDeclaredAs("UNDECLARED");

function binding(
	tier: ModelAssignment["dataHandlingTier"],
	model: AvailableLlmModel,
	overrides: Partial<ModelAssignment> = {},
): ModelAssignment {
	const live = (overrides.enabled ?? true) && (overrides.ready ?? true);
	const purpose = overrides.purpose ?? "PRACTICE_REVIEW";
	return {
		purpose,
		dataHandlingTier: tier,
		instanceModelId: model.scope === "SHARED" ? model.id : undefined,
		workspaceModelId: model.scope === "WORKSPACE" ? model.id : undefined,
		enabled: true,
		ready: true,
		timeoutSeconds: 600,
		servedTiers: live ? servedAlone(purpose, tier) : [],
		...overrides,
	};
}

const partiallyCovered: ModelAssignment[] = [
	binding("IN_HOUSE", inHouseModel),
	binding("CLOUD", cloudModel, { ready: false }),
	binding("UNDECLARED", undeclaredModel, { servedTiers: [] }),
];

const everyoneCovered: ModelAssignment[] = [
	binding("IN_HOUSE", inHouseModel),
	binding("IN_HOUSE", inHouseModel, { purpose: "CONVERSATION" }),
];

const reviewsOnBothTiers: ModelAssignment[] = [
	binding("IN_HOUSE", inHouseModel),
	binding("IN_HOUSE", inHouseModel, { purpose: "CONVERSATION" }),
	binding("CLOUD", cloudModel, { servedTiers: [] }),
];

const statusLabel = (status: PurposeStatus) => PURPOSE_STATUS_DEFS[status].label;

async function expectNoStatusBadge(canvas: Scope) {
	for (const status of Object.keys(PURPOSE_STATUS_DEFS).filter(isPurposeStatus)) {
		await expect(canvas.queryByText(statusLabel(status), { ignore: ".sr-only" })).toBeNull();
	}
}

const isPurposeStatus = (value: string): value is PurposeStatus =>
	Object.hasOwn(PURPOSE_STATUS_DEFS, value);

const meta = preview.meta({
	component: ModelAssignmentsPage,
	parameters: { layout: "fullscreen" },
	decorators: [withStandardPage],
	tags: ["page"],
	args: {
		workspaceSlug: "acme",
		state: { status: "ready" },
		bindings: [binding("IN_HOUSE", inHouseModel)],
		availableModels: mockAvailableModels,
		practicesEnabled: true,
		ownProviderAllowed: true,
		pendingWrites: new Map(),
		onFocusPurposeClosed: fn(),
		onSave: fn(),
		onTurnOff: fn(),
	},
});

/** The page explains, through the admin guide, how a member's AI choice limits the models below. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("link", {
				name: "How a member’s AI choice limits which model serves them (opens in a new tab)",
			}),
		).toHaveAttribute(
			"href",
			expect.stringMatching(/\/user\/ai-models#data-handling-and-ai-choices$/u),
		);
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Reviews and conversations" })).toBeVisible();
		await expect(canvas.queryByRole("button", { name: /Practice reviews/u })).toBeNull();
		await expect(await canvas.findByText("Loading model assignments…")).toBe(
			canvas.getByRole("status"),
		);
	},
});

export const LoadForbidden = meta.story({
	args: {
		state: {
			status: "error",
			pending: false,
			error: {
				type: "about:blank",
				title: "Forbidden",
				status: 403,
				detail: "You are not an admin of this workspace.",
				instance: "/workspaces/acme/model-assignments",
			},
			onRetry: fn(),
		},
	},
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("You do not have access to AI models")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Retry" })).toBeNull();
	},
});

const retryLoad = fn();

export const LoadFailed = meta.story({
	args: {
		state: {
			status: "error",
			pending: false,
			error: { status: 503, title: "Service Unavailable" },
			onRetry: retryLoad,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load AI models")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: /Practice reviews/u })).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(retryLoad).toHaveBeenCalledOnce();
	},
});

export const Quiet = meta.story({
	args: { bindings: everyoneCovered },
	play: async ({ canvas }) => {
		for (const title of ["Practice reviews", "Ask Hephaestus"]) {
			await expect(trigger(canvas, title)).toHaveAttribute("aria-expanded", "false");
		}
		await expectNoStatusBadge(canvas);
		await expect(trigger(canvas, "Practice reviews")).toHaveAccessibleName(
			expect.stringContaining(
				`In-house: ${inHouseModel.displayName} Cloud: ${inHouseModel.displayName} In-house`,
			),
		);
	},
});

/** A cloud review model reviews no member who chose In-house, so the row names that gap. */
export const CloudReviewModelOnly = meta.story({
	args: { bindings: [binding("CLOUD", cloudModel)] },
	play: async ({ canvas }) => {
		await expect(trigger(canvas, "Practice reviews")).toHaveAccessibleName(
			expect.stringContaining(
				`In-house: none Cloud: ${cloudModel.displayName} ${statusLabel("PARTLY_SET")}`,
			),
		);
	},
});

/** A conversation follows the member’s choice, so a cloud model alone leaves In-house members out. */
export const PartlySet = meta.story({
	args: { bindings: [binding("CLOUD", cloudModel, { purpose: "CONVERSATION" })] },
	play: async ({ canvas }) => {
		const conversations = trigger(canvas, "Ask Hephaestus");
		await expect(conversations).toHaveAccessibleName(
			expect.stringContaining(
				`In-house: none Cloud: ${cloudModel.displayName} ${statusLabel("PARTLY_SET")}`,
			),
		);
		await expect(
			within(conversations).getByText(statusLabel("PARTLY_SET"), { ignore: ".sr-only" }),
		).toBeVisible();
		await expect(conversations).toHaveAttribute("aria-expanded", "false");
	},
});

export const TiersPartiallyCovered = meta.story({
	args: { bindings: partiallyCovered },
	play: async ({ canvas }) => {
		const reviewsTrigger = trigger(canvas, "Practice reviews");
		await expect(reviewsTrigger).toHaveAttribute("aria-expanded", "true");
		await expect(reviewsTrigger).toHaveAccessibleName(
			expect.stringContaining(
				`In-house: ${inHouseModel.displayName} Cloud: ${inHouseModel.displayName} In-house ${statusLabel("NEEDS_ATTENTION")}`,
			),
		);
		const reviews = within(canvas.getByRole("region", { name: "Practice reviews" }));

		await expect(row(reviews, "In-house").queryByText("Not ready")).toBeNull();
		await expect(row(reviews, "Cloud").getByText("Not ready")).toBeVisible();

		await userEvent.click(row(reviews, "Cloud").getByRole("combobox", { name: /Cloud/u }));
		await expect(await screen.findByRole("option", { name: /^GPT-5 /u })).toBeVisible();
		await expect(screen.queryByRole("option", { name: /Local Llama/u })).toBeNull();
		await expect(screen.queryByRole("option", { name: /My OpenAI key/u })).toBeNull();
	},
});

/** No AI choice allows an undeclared model, so it covers no conversation. */
export const NothingCovered = meta.story({
	args: { bindings: [binding("UNDECLARED", undeclaredModel, { purpose: "CONVERSATION" })] },
	play: async ({ canvas }) => {
		await expect(trigger(canvas, "Ask Hephaestus")).toHaveAccessibleName(
			expect.stringContaining(`In-house: none Cloud: none ${statusLabel("NOT_SET")}`),
		);
		const undeclared = row(await openPurpose(canvas, "Ask Hephaestus"), UNDECLARED_ROW);
		await expect(undeclared.getByText(/no conversation uses it\./u)).toBeVisible();
	},
});

/** The undeclared assignment is a review fallback; conversations offer it only to be cleared. */
export const UndeclaredRowOnlyForReviews = meta.story({
	args: { bindings: everyoneCovered },
	play: async ({ canvas }) => {
		const reviews = await openPurpose(canvas, "Practice reviews");
		await expect(
			row(reviews, UNDECLARED_ROW).getByText(/when no In-house or Cloud assignment is ready/u),
		).toBeVisible();
		const conversations = await openPurpose(canvas, "Ask Hephaestus");
		await expect(conversations.queryByRole("group", { name: UNDECLARED_ROW })).toBeNull();
	},
});

export const SlotRejected = meta.story({
	args: {
		bindings: partiallyCovered,
		availableModels: [
			...mockAvailableModels,
			{ ...inHouseModel, id: 99, displayName: "Local Qwen (self-hosted)" },
		],
		saveErrors: {
			[bindingTargetKey({ purpose: "PRACTICE_REVIEW", tier: "IN_HOUSE" })]:
				"This model is declared as Cloud. Assign it under Cloud.",
		},
	},
	play: async ({ canvas, args }) => {
		const reviews = await openPurpose(canvas, "Practice reviews");
		const inHouse = row(reviews, "In-house");
		await userEvent.click(inHouse.getByRole("switch", { name: /^Use this model/u }));
		await userEvent.click(saveButton(reviews));
		await expect(args.onSave).toHaveBeenCalledOnce();
		await expect(args.onSave).toHaveBeenCalledWith(
			{ purpose: "PRACTICE_REVIEW", tier: "IN_HOUSE" },
			expect.objectContaining({ instanceModelId: 2 }),
		);
		const picker = inHouse.getByRole("combobox", { name: /In-house/u });
		await expect(picker).toHaveTextContent("Local Llama (self-hosted)");
		await expect(picker).toHaveAttribute("aria-invalid", "true");
		await expect(picker).toHaveAccessibleDescription(
			/This model is declared as Cloud\. Assign it under Cloud\./u,
		);

		await userEvent.click(picker);
		await userEvent.click(await screen.findByRole("option", { name: /^Local Qwen/u }));
		await expect(picker).toHaveTextContent("Local Qwen (self-hosted)");
		await expect(picker).toHaveAttribute("aria-invalid", "false");
		await expect(inHouse.queryByRole("alert")).toBeNull();
		await expect(picker).not.toHaveAccessibleDescription(/declared as Cloud/u);
	},
});

/** A bound model that was re-declared keeps its name on the row, which says why it stopped. */
export const BoundModelMoved = meta.story({
	args: {
		bindings: [binding("IN_HOUSE", cloudModel, { ready: false })],
	},
	play: async ({ canvas }) => {
		const inHouse = row(await openPurpose(canvas, "Practice reviews"), "In-house");
		await expect(inHouse.getByText("Not ready")).toBeVisible();
		const picker = inHouse.getByRole("combobox", { name: /In-house/u });
		await expect(picker).toHaveTextContent("GPT-5");
		await expect(picker).toHaveAccessibleDescription(
			"GPT-5 is now declared as Cloud and no longer serves this assignment. Choose another model, or clear the assignment.",
		);
	},
});

/** With no other model of the row's tier on offer, the picker has nothing to choose, so the hint says so. */
export const BoundModelMovedNoAlternative = meta.story({
	args: {
		bindings: [binding("IN_HOUSE", cloudModel, { ready: false })],
		availableModels: [cloudModel],
	},
	play: async ({ canvas }) => {
		const inHouse = row(await openPurpose(canvas, "Practice reviews"), "In-house");
		const picker = inHouse.getByRole("combobox", { name: /In-house/u });
		await expect(picker).toBeDisabled();
		await expect(picker).toHaveAccessibleDescription(
			"GPT-5 is now declared as Cloud and no longer serves this assignment. Clear the assignment, or ask an instance admin for a model declared as In-house.",
		);
		await expect(inHouse.getByRole("button", { name: /^Clear assignment/u })).toBeEnabled();
	},
});

export const NoModelsAvailable = meta.story({
	args: {
		bindings: [],
		availableModels: [],
		providerPanel: (
			<WorkspaceLlmProviderPanel
				state={{ status: "ready", connections: [], models: [] }}
				registrationAllowed
				testResults={new Map()}
				testingConnectionIds={new Set()}
				writingConnectionIds={new Set()}
				writingModelIds={new Set()}
				onAddConnection={fn()}
				onEditConnection={fn()}
				onTestConnection={fn()}
				onDisconnect={fn()}
				onAddModel={fn()}
				onEditModel={fn()}
				onDeleteModel={fn()}
			/>
		),
	},
	play: async ({ canvas }) => {
		await expect(trigger(canvas, "Practice reviews")).toHaveAttribute("aria-expanded", "true");
		const reviews = within(canvas.getByRole("region", { name: "Practice reviews" }));
		await expect(
			row(reviews, "Cloud").getByText(/No model for this use declared as/u),
		).toHaveTextContent(
			"No model for this use declared as Cloud is available yet. Ask an instance admin, or add one to a provider under Your providers.",
		);
		await expect(
			row(reviews, UNDECLARED_ROW).getByText(/No model for this use is available yet/u),
		).toBeVisible();
		await expect(canvas.getByText("Connect your own provider")).toBeVisible();
	},
});

export const NoModelsOwnProvidersBlocked = meta.story({
	args: { bindings: [], availableModels: [], ownProviderAllowed: false },
	play: async ({ canvas }) => {
		const reviews = within(canvas.getByRole("region", { name: "Practice reviews" }));
		await expect(
			row(reviews, "Cloud").getByText(/No model for this use declared as/u),
		).toHaveTextContent(
			"No model for this use declared as Cloud is available yet. Ask an instance admin to share one.",
		);
		await expect(
			row(reviews, UNDECLARED_ROW).getByText(/No model for this use is available yet/u),
		).toHaveTextContent(
			"No model for this use is available yet. Ask an instance admin to share one.",
		);
	},
});

export const ProjectReviewsDisabled = meta.story({
	args: {
		bindings: partiallyCovered,
		practicesEnabled: false,
	},
	play: async ({ canvas }) => {
		const summary = trigger(canvas, "Practice reviews");
		await expect(summary).toHaveAttribute("aria-expanded", "false");
		const unused = "(not used while practice reviews are off)";
		await expect(summary).toHaveAccessibleName(
			expect.stringContaining(
				`In-house: ${inHouseModel.displayName} ${unused} Cloud: ${cloudModel.displayName} ${unused} ${UNDECLARED_ROW}: ${undeclaredModel.displayName} ${unused} ${statusLabel("OFF")}`,
			),
		);
		for (const model of [inHouseModel, cloudModel, undeclaredModel]) {
			await expect(within(summary).getByText(model.displayName)).toBeVisible();
		}
		await expect(within(summary).getAllByText(unused)).toHaveLength(3);
		await expect(
			canvas.getByText(/Practice reviews are off, so their model is not used\./u),
		).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Open review settings" })).toHaveAttribute(
			"href",
			"/w/acme/admin/practices/review?section=automated-review",
		);

		const reviews = await openPurpose(canvas, "Practice reviews");
		await expect(reviews.queryByText("Not ready")).toBeNull();
		await expect(reviews.queryByRole("alert")).toBeNull();
		// An assignment can be prepared while reviews are off.
		await expect(row(reviews, "In-house").getByRole("combobox")).toBeEnabled();
		await expect(trigger(canvas, "Ask Hephaestus")).toHaveAccessibleName(
			expect.stringContaining(`In-house: none Cloud: none ${statusLabel("NOT_SET")}`),
		);
	},
});

export const ReviewsOffWithOneAssignment = meta.story({
	args: { practicesEnabled: false, bindings: [binding("IN_HOUSE", inHouseModel)] },
	play: async ({ canvas }) => {
		await expect(trigger(canvas, "Practice reviews")).toHaveAccessibleName(
			expect.stringContaining(
				`In-house: ${inHouseModel.displayName} (not used while practice reviews are off) Cloud: none ${UNDECLARED_ROW}: none ${statusLabel("OFF")}`,
			),
		);
	},
});

export const Saving = meta.story({
	args: {
		bindings: partiallyCovered,
		pendingWrites: new Map([
			[bindingTargetKey({ purpose: "PRACTICE_REVIEW", tier: "IN_HOUSE" }), "SAVE"],
		]),
	},
	play: async ({ canvas }) => {
		const reviews = within(canvas.getByRole("region", { name: "Practice reviews" }));
		const inHouse = row(reviews, "In-house");
		await expect(
			reviews.getByRole("button", { name: "Saving… to Practice reviews" }),
		).toHaveAttribute("aria-disabled", "true");
		await expect(inHouse.getByRole("button", { name: /^Clear assignment/u })).toBeDisabled();
		// The other tier of the purpose, and the other purpose, stay editable.
		await expect(row(reviews, "Cloud").getByRole("combobox")).toBeEnabled();
		const conversations = await openPurpose(canvas, "Ask Hephaestus");
		await expect(conversations.queryByRole("button", { name: /^Saving…/u })).toBeNull();
	},
});

export const Clearing = meta.story({
	args: {
		bindings: partiallyCovered,
		pendingWrites: new Map([
			[bindingTargetKey({ purpose: "PRACTICE_REVIEW", tier: "IN_HOUSE" }), "CLEAR"],
		]),
	},
	play: async ({ canvas }) => {
		const reviews = within(canvas.getByRole("region", { name: "Practice reviews" }));
		const inHouse = row(reviews, "In-house");
		await expect(inHouse.getByRole("button", { name: "Clearing… for In-house" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(inHouse.getByRole("combobox")).toBeDisabled();
		await expect(
			row(reviews, "Cloud").getByRole("button", { name: /^Clear assignment/u }),
		).toBeEnabled();
	},
});

export const DeepLinkedPurpose = meta.story({
	args: { bindings: everyoneCovered, focusPurpose: "CONVERSATION" },
	play: async ({ canvas, args }) => {
		const conversations = trigger(canvas, "Ask Hephaestus");
		await expect(conversations).toHaveAttribute("aria-expanded", "true");
		await expect(trigger(canvas, "Practice reviews")).toHaveAttribute("aria-expanded", "false");
		await waitFor(async () => {
			const { top } = conversations.getBoundingClientRect();
			await expect(top).toBeLessThan(window.innerHeight);
			await expect(top).toBeGreaterThanOrEqual(0);
		});
		// The row says who each model answers, so the text above the table need not.
		canvas.getByText(
			"For members who chose In-house. Members who chose Cloud get it while no Cloud assignment is ready.",
		);
		canvas.getByText("For members who chose Cloud.");
		await userEvent.click(conversations);
		await expect(args.onFocusPurposeClosed).toHaveBeenCalledOnce();
	},
});

export const AdvancedDisclosure = meta.story({
	play: async ({ canvas }) => {
		const reviews = row(await openPurpose(canvas, "Practice reviews"), "In-house");
		await openAdvanced(reviews);
		// A review's pace follows capacity, so its row offers no count of reviews at once.
		await expect(reviews.getByLabelText(/^Timeout \(seconds\)/u)).toBeVisible();
		await expect(reviews.queryByLabelText(/^Max concurrent reviews/u)).toBeNull();
		const conversations = row(await openPurpose(canvas, "Ask Hephaestus"), "In-house");
		await openAdvanced(conversations);
		await expect(conversations.queryByLabelText(/^Max concurrent reviews/u)).toBeNull();
		await expect(conversations.getByLabelText(/^Timeout \(seconds\)/u)).toHaveValue("900");
	},
});

export const InvalidRunLimit = meta.story({
	play: async ({ args, canvas }) => {
		const reviews = await openPurpose(canvas, "Practice reviews");
		const inHouse = row(reviews, "In-house");
		await openAdvanced(inHouse);

		const timeout = inHouse.getByLabelText(/^Timeout \(seconds\)/u);
		await userEvent.clear(timeout);
		await userEvent.click(saveButton(reviews));

		await expect(timeout).toHaveAttribute("aria-invalid", "true");
		await expect(timeout).toHaveAccessibleDescription("Enter a number of seconds.");
		await expect(args.onSave).not.toHaveBeenCalled();
	},
});

export const MobileReflow = meta.story({
	args: { bindings: reviewsOnBothTiers },
	parameters: {
		layout: "fullscreen",
		chromatic: { viewports: [320, 375, 768] },
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		const reviews = await openPurpose(canvas, "Practice reviews");
		await expectNoPageOverflow();
		const save = saveButton(reviews);
		// Vertical page scrolling is expected; saving must not need horizontal scrolling.
		save.scrollIntoView({ block: "center" });
		await expectControlOnScreen(save);
	},
});

export const InUse = meta.story({
	args: { bindings: reviewsOnBothTiers },
	play: async ({ canvas }) => {
		const glyphTone = (title: string) => {
			const glyph = trigger(canvas, title).querySelector("svg");
			if (glyph === null) {
				throw new Error(`The ${title} row draws no kind mark`);
			}
			return getComputedStyle(glyph).color;
		};
		await expect(glyphTone("Ask Hephaestus")).toBe(glyphTone("Practice reviews"));
		await expect(trigger(canvas, "Ask Hephaestus")).toHaveAccessibleName(
			expect.stringContaining(
				`In-house: ${inHouseModel.displayName} Cloud: ${inHouseModel.displayName} In-house`,
			),
		);

		// The opened row names the same model for Cloud as the closed row, and says where it comes from.
		const reviews = await openPurpose(canvas, "Practice reviews");
		await expect(
			row(reviews, "Cloud").getByText(/^Members who chose Cloud now get/u),
		).toHaveTextContent(
			`Members who chose Cloud now get ${inHouseModel.displayName} from the In-house assignment.`,
		);
		await expect(row(reviews, "In-house").queryByText(/^Members who chose .* now get/u)).toBeNull();
	},
});

export const Dark = meta.story({
	args: { bindings: reviewsOnBothTiers },
	globals: { theme: "dark" },
});

export const RefreshFailed = meta.story({
	args: {
		bindings: partiallyCovered,
		refreshFailure: { error: { status: 503 }, pending: false, onRetry: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not refresh AI models")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeEnabled();
		const inHouse = row(await openPurpose(canvas, "Practice reviews"), "In-house");
		await expect(inHouse.getByRole("combobox", { name: /In-house/u })).toHaveTextContent(
			"Local Llama",
		);
		await expect(inHouse.getByRole("combobox", { name: /In-house/u })).toBeEnabled();
	},
});

export const RefreshRetrying = meta.story({
	args: {
		bindings: partiallyCovered,
		refreshFailure: { error: { status: 503 }, pending: true, onRetry: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Retrying…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});
