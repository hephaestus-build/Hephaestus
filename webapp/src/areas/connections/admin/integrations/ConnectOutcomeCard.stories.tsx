import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { ConnectOutcomeCard } from "./ConnectOutcomeCard";

/** Shown after a visit to the provider that came back without a workspace. */
const meta = preview.meta({
	component: ConnectOutcomeCard,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: { workspaceSlug: "intro-course" },
	decorators: [
		(Story) => (
			<div className="mx-auto w-full max-w-md">
				<Story />
			</div>
		),
	],
});

/** The card cannot read the stored connection, so it reports no success. */
export const AnswerReceived = meta.story({
	args: { status: "success" },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", {
				name: "Open your integrations to see whether it is connected",
			}),
		).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Open integrations" })).toHaveAttribute(
			"href",
			"/w/intro-course/admin/integrations",
		);
	},
});

export const Failed = meta.story({
	args: { status: "error", reason: "not_owner" },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("Only an owner of the GitHub account can connect its installation."),
		).toBeVisible();
	},
});

/** A workspace that was connected before takes the app only on the account that it used then. */
export const OtherAccount = meta.story({
	args: { status: "error", reason: "other_account" },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(/could not confirm .* that this workspace used before/u),
		).toBeVisible();
	},
});

/** Workspaces cannot see each other, so the text does not say which one holds the connection. */
export const ConnectedElsewhere = meta.story({
	args: { status: "error", reason: "connected_elsewhere" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/or ask an instance admin/u)).toBeVisible();
	},
});

/** A reason without a text of its own asks for another try and does not show its code. */
export const UnknownReason = meta.story({
	args: { status: "error", reason: "not_a_reason" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The connection did not finish. Start it again.")).toBeVisible();
		await expect(canvas.queryByText(/not_a_reason/u)).toBeNull();
	},
});

/** The longest text at the width of a small phone. */
export const LongReasonNarrow = meta.story({
	args: { status: "error", reason: "installation_unusable" },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Open integrations" })).toBeVisible();
	},
});

export const NoOutcome = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { name: "Open an integration from workspace administration" }),
		).toBeVisible();
	},
});

/** Without a workspace of the reader there are no integrations to open. */
export const NoWorkspace = meta.story({
	args: { status: "error", reason: "workspace_not_found", workspaceSlug: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Back to app" })).toBeVisible();
	},
});
