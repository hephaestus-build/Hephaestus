import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { WorkspaceConversationNotice } from "./WorkspaceConversationNotice";

/**
 * Every sentence here is quoted from `CONVERSATION_NOTICE_COPY`, the one home for the notice's words,
 * so the same fact is never paraphrased between the setup page and Hephaestus's own screen; the choice an
 * `unavailable` notice names takes its title from the registry, so it reads exactly as its card did.
 * The link carries `returnTo` so changing the choice lands the reader back in the conversation they
 * left.
 */
const meta = preview.meta({
	component: WorkspaceConversationNotice,
	parameters: { layout: "centered" },
	args: {
		workspaceSlug: "acme",
		returnTo: "/w/acme/conversation",
		notice: { reason: "no-ai" },
		isAdmin: false,
		practiceReviews: true,
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 2 })).toHaveTextContent(
			"Ask Hephaestus is off for you",
		);
		await expect(canvas.getByRole("link", { name: "Change your AI choice" })).toHaveAttribute(
			"href",
			expect.stringContaining("returnTo=/w/acme/conversation"),
		);
	},
});

/** Where practice reviews are off, Mentoring has no Feedback tab, and the notice says so. */
export const NoAiWithoutPracticeReviews = meta.story({
	args: { practiceReviews: false },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				/Practice reviews are off in this workspace, so Mentoring has no Feedback tab here\./u,
			),
		).toBeVisible();
		await expect(canvas.queryByText(/past feedback/u)).not.toBeInTheDocument();
		await expect(canvas.getByRole("link", { name: "Change your AI choice" })).toBeVisible();
	},
});

export const ChoiceRequired = meta.story({
	args: { notice: { reason: "choice-required" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 2 })).toHaveTextContent(
			"Choose which AI may answer your questions",
		);
		await expect(canvas.getByRole("link", { name: "Make your AI choice" })).toHaveAttribute(
			"href",
			expect.stringContaining("returnTo=/w/acme/conversation"),
		);
	},
});

/** The member has no model to choose yet, and asks an admin. */
export const NotSetUp = meta.story({
	args: { notice: { reason: "not-set-up" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 2 })).toHaveTextContent(
			"Ask Hephaestus is not set up in this workspace yet",
		);
		await expect(canvas.queryByRole("link")).not.toBeInTheDocument();
	},
});

/** An admin gets the way to the model instead of the advice to ask an admin. */
export const NotSetUpAsAdmin = meta.story({
	args: { notice: { reason: "not-set-up" }, isAdmin: true },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(/ask a workspace admin/iu)).toBeNull();
		await expect(canvas.getByRole("link", { name: "Open AI models" })).toHaveAttribute(
			"href",
			"/w/acme/admin/models",
		);
	},
});

/** The member's personal data was erased, so Hephaestus does not answer them and nothing they choose changes it. */
export const Erased = meta.story({
	args: { notice: { reason: "erased" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 2 })).toHaveTextContent(
			"Hephaestus cannot reply to you",
		);
		await expect(canvas.queryByRole("link")).not.toBeInTheDocument();
	},
});

/** Recovery paused Hephaestus. The member can only wait, so there is no link. */
export const Paused = meta.story({
	args: { notice: { reason: "paused" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 2 })).toHaveTextContent(
			"Hephaestus is paused",
		);
		await expect(canvas.queryByRole("link")).not.toBeInTheDocument();
	},
});

/** An admin turned private conversations off. The member can only wait, so there is no link. */
export const Off = meta.story({
	args: { notice: { reason: "off" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 2 })).toHaveTextContent(
			"Private conversations are off",
		);
		await expect(canvas.queryByRole("link")).not.toBeInTheDocument();
	},
});

/** The saved choice has a model, and the server still cannot answer. Nothing the member can change helps. */
export const NotNow = meta.story({
	args: { notice: { reason: "not-now" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 2 })).toHaveTextContent(
			"Hephaestus cannot answer right now",
		);
		await expect(canvas.queryByText(/model/u)).toBeNull();
		await expect(canvas.queryByRole("link")).not.toBeInTheDocument();
	},
});

export const Unavailable = meta.story({
	args: { notice: { reason: "unavailable", choice: "CLOUD" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 2 })).toHaveTextContent(
			"Ask Hephaestus is not set up for your AI choice yet",
		);
		// The title is emphasised so its comma does not split the sentence.
		const title = canvas.getByText("Cloud", {
			selector: "em",
		});
		await expect(title).toBeVisible();
		await expect(title.parentElement).toHaveTextContent(
			"No conversation model is set up for Cloud in this workspace. Hephaestus keeps your choice. You can change it or ask a workspace admin to set up a model.",
		);
		await expect(canvas.getByRole("link", { name: "Change your AI choice" })).toHaveAttribute(
			"href",
			expect.stringContaining("returnTo=/w/acme/conversation"),
		);
	},
});

export const UnavailableAsAdmin = meta.story({
	args: { notice: { reason: "unavailable", choice: "CLOUD" }, isAdmin: true },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(/ask a workspace admin/iu)).toBeNull();
		await expect(canvas.getByRole("link", { name: "Open AI models" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Change your AI choice" })).toBeVisible();
	},
});
