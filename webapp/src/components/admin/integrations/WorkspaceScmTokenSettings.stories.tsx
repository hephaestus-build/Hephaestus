import { expect, fn, userEvent, waitFor } from "storybook/test";
import preview from "#.storybook/preview";
import { ApplyAlertUpdate, expectAlertUpdate } from "@/stories/alert-update";

import { formatCalendarDate } from "@/lib/dates";
import { STORY_NOW, daysAfter, hoursBefore } from "@/stories/story-clock";

import { WorkspaceConnectionStateNotice } from "./WorkspaceConnectionStateNotice";
import { WorkspaceScmTokenSettings } from "./WorkspaceScmTokenSettings";

const meta = preview.meta({
	component: WorkspaceScmTokenSettings,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		providerLabel: "GitHub",
		isSaving: false,
		error: null,
		onSave: fn(async () => true),
	},
});

export const Empty = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByLabelText("New personal access token")).toHaveAttribute(
			"type",
			"password",
		);
		await expect(canvas.getByRole("button", { name: "Replace token" })).toBeDisabled();
	},
});

export const ReconnectGitLab = meta.story({
	args: { providerLabel: "GitLab", reconnect: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Reconnect GitLab" })).toBeDisabled();
		await expect(canvas.queryByText("The token expiry is not available yet.")).toBeNull();
	},
});

export const ReconnectingGitLab = meta.story({
	args: { providerLabel: "GitLab", reconnect: true, isSaving: true },
});

export const ReconnectGitLabError = meta.story({
	args: {
		providerLabel: "GitLab",
		reconnect: true,
		error: new Error("The token cannot read this group."),
	},
});

export const Saving = meta.story({
	args: { isSaving: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Replacing token…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(canvas.getByLabelText("New personal access token")).toBeDisabled();
	},
});

export const SaveError = meta.story({
	args: { error: new Error("The replacement could not be stored. Try again.") },
});

export const UnreadableGitLabToken = meta.story({
	args: { providerLabel: "GitLab" },
	globals: { viewport: { value: "reflow" } },
	render: (args) => (
		<div className="space-y-4">
			<WorkspaceConnectionStateNotice
				connectionState="ACTIVE"
				displayName={args.providerLabel}
				credentialsUnreadableSince={new Date(STORY_NOW)}
				credentialRecovery="Replace it using the personal access token form below"
			/>
			<WorkspaceScmTokenSettings {...args} />
		</div>
	),
	play: async ({ canvas }) => {
		canvas.getByText("The stored token cannot be read");
		await expect(canvas.getByLabelText("New personal access token")).toBeEnabled();
	},
});

const GITHUB_EXPIRY_UNKNOWN =
	"The token expiry is not available for this connection. Check the token in GitHub and replace it below if it has expired or been revoked.";

/** A check time without an expiry date proves "no expiry" only for GitLab. */
export const GitHubExpiryUnknown = meta.story({
	args: { tokenExpiryCheckedAt: hoursBefore(2) },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(GITHUB_EXPIRY_UNKNOWN)).toBeVisible();
		await expect(canvas.queryByText("The token has no expiry.")).toBeNull();
		await expect(canvas.getByLabelText("New personal access token")).toBeEnabled();
	},
});

export const GitHubExpiryDate = meta.story({
	args: { tokenExpiresAt: daysAfter(30), tokenExpiryCheckedAt: hoursBefore(2) },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/^The token expires on \d{1,2} \w+ \d{4}\.$/u)).toBeVisible();
		await expect(canvas.queryByText(GITHUB_EXPIRY_UNKNOWN)).toBeNull();
	},
});

export const GitHubExpiryError = meta.story({
	args: { tokenMetadataError: new Error("Unavailable") },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load the token expiry.")).toBeVisible();
		await expect(canvas.queryByText(GITHUB_EXPIRY_UNKNOWN)).toBeNull();
		await expect(canvas.getByLabelText("New personal access token")).toBeEnabled();
	},
});

export const UnreadableGitHubToken = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: (args) => (
		<div className="space-y-4">
			<WorkspaceConnectionStateNotice
				connectionState="ACTIVE"
				displayName={args.providerLabel}
				credentialsUnreadableSince={hoursBefore(1)}
				credentialRecovery="Replace it using the personal access token form below"
			/>
			<WorkspaceScmTokenSettings {...args} />
		</div>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The stored token cannot be read")).toBeVisible();
		await expect(canvas.getByText(GITHUB_EXPIRY_UNKNOWN)).toBeVisible();
		await expect(canvas.getByLabelText("New personal access token")).toBeEnabled();
	},
});

export const FailedReplacementKeepsDraft = meta.story({
	args: {
		error: {
			status: 409,
			title: "Conflict",
			detail: "This connection changed. Reload before replacing its token.",
		},
		onSave: fn(async () => false),
	},
	play: async ({ args, canvas }) => {
		const input = canvas.getByLabelText("New personal access token");
		await userEvent.type(input, "replacement-token");
		await userEvent.click(canvas.getByRole("button", { name: "Replace token" }));
		await expect(args.onSave).toHaveBeenCalledWith("replacement-token");
		await expect(input).toHaveValue("replacement-token");
		await expect(
			canvas.getByText("This connection changed. Reload before replacing its token."),
		).toBeVisible();
	},
});

export const SuccessfulReplacement = meta.story({
	play: async ({ canvas }) => {
		const input = canvas.getByLabelText("New personal access token");
		await userEvent.type(input, "replacement-token");
		await userEvent.click(canvas.getByRole("button", { name: "Replace token" }));
		await waitFor(async () => expect(input).toHaveValue(""));
	},
});

// The daily check reports CREDENTIAL_EXPIRING only for an expiry still ahead of it.
const EXPIRING_TOKEN_EXPIRES_AT = daysAfter(5);

export const ExpiringGitLabToken = meta.story({
	args: {
		providerLabel: "GitLab",
		tokenExpiresAt: EXPIRING_TOKEN_EXPIRES_AT,
		tokenExpiryCheckedAt: new Date(STORY_NOW),
		attentionProblem: "CREDENTIAL_EXPIRING",
	},
	render: (args) => (
		<ApplyAlertUpdate>
			{(updated) => (
				<WorkspaceScmTokenSettings
					{...args}
					attentionProblem={updated ? args.attentionProblem : undefined}
				/>
			)}
		</ApplyAlertUpdate>
	),
	play: async ({ canvas }) => {
		await expectAlertUpdate(canvas, "The GitLab token is about to expire", async () =>
			userEvent.click(canvas.getByRole("button", { name: "Apply update" })),
		);
		await expect(
			canvas.getByText(`The token expires on ${formatCalendarDate(EXPIRING_TOKEN_EXPIRES_AT)}.`),
		).toBeVisible();
		await expect(
			canvas.getByText("Hephaestus could not rotate it. Replace it below to keep sync working."),
		).toBeVisible();
	},
});

export const RefusedGitLabToken = meta.story({
	args: { providerLabel: "GitLab", attentionProblem: "CREDENTIAL_REVOKED" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("GitLab no longer accepts this token")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Replace token" })).toBeDisabled();
		await userEvent.type(canvas.getByLabelText("New personal access token"), "replacement");
		await expect(canvas.getByRole("button", { name: "Replace token" })).toBeEnabled();
	},
});

export const RefusedGitHubToken = meta.story({
	args: { providerLabel: "GitHub", attentionProblem: "CREDENTIAL_REVOKED" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("GitHub no longer accepts this token")).toBeVisible();
	},
});

export const GitLabNoExpiry = meta.story({
	args: { providerLabel: "GitLab", tokenExpiryCheckedAt: new Date(STORY_NOW) },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The token has no expiry.")).toBeVisible();
	},
});

export const LoadingGitLabExpiry = meta.story({
	args: { providerLabel: "GitLab", isLoadingTokenMetadata: true },
});
export const GitLabExpiryError = meta.story({
	args: { providerLabel: "GitLab", tokenMetadataError: new Error("Unavailable") },
});
