import { expect, fn, userEvent, waitFor } from "storybook/test";
import preview from "#.storybook/preview";
import { CredentialChallenge, expectCredentialChallenge } from "@/stories/credential-confirmation";

import { formatCalendarDate } from "@/lib/dates";
import { STORY_NOW, daysAfter, hoursBefore } from "@/stories/story-clock";

import { WorkspaceConnectionStateNotice } from "./WorkspaceConnectionStateNotice";
import { SCM_CONNECTION_HEADING_ID, WorkspaceScmTokenSettings } from "./WorkspaceScmTokenSettings";

const meta = preview.meta({
	component: WorkspaceScmTokenSettings,
	parameters: { layout: "padded" },
	args: {
		providerLabel: "GitHub",
		pending: false,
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
	args: { providerLabel: "GitLab", reconnectAccount: "acme/coursework" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/to the GitLab group acme\/coursework with/u)).toBeVisible();
		await expect(canvas.getByRole("heading", { name: "Access token" })).toBeVisible();
		await expect(canvas.getByLabelText("New access token")).toBeEnabled();
		await expect(canvas.getByRole("button", { name: "Reconnect GitLab" })).toBeDisabled();
		await expect(canvas.queryByText("The token expiry is not available yet.")).toBeNull();
	},
});

/** A token connection reads only the repositories that an admin adds, so the card says to add them again. */
export const ReconnectGitHub = meta.story({
	args: { reconnectAccount: "acme" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Personal access token" })).toBeVisible();
		await expect(canvas.getByText(/to the GitHub account acme with/u)).toBeVisible();
		await expect(canvas.getByText(/add each repository to monitor again/u)).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Reconnect GitHub" })).toBeDisabled();
	},
});

export const ReconnectGitHubError = meta.story({
	args: { reconnectAccount: "acme", error: {} },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not reconnect GitHub. Try again.")).toBeVisible();
	},
});

export const ReconnectingGitLab = meta.story({
	args: { providerLabel: "GitLab", reconnectAccount: "acme/coursework", pending: true },
});

export const ReconnectGitLabError = meta.story({
	args: {
		providerLabel: "GitLab",
		reconnectAccount: "acme/coursework",
		error: new Error("The token cannot read this group."),
	},
});

export const Saving = meta.story({
	args: { pending: true },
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
				displayName={args.providerLabel}
				kind="GITLAB"
				problem={{ type: "CREDENTIAL_UNREADABLE", action: "REPLACE_TOKEN" }}
			/>
			<WorkspaceScmTokenSettings {...args} />
		</div>
	),
	play: async ({ canvas }) => {
		canvas.getByText("The stored token cannot be read");
		await expect(canvas.getByLabelText("New access token")).toBeEnabled();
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
				displayName={args.providerLabel}
				kind="GITHUB"
				problem={{ type: "CREDENTIAL_UNREADABLE", action: "REPLACE_TOKEN" }}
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
		await userEvent.click(canvas.getByRole("button", { name: "Show token" }));
		await expect(input).toHaveAttribute("type", "text");
		await userEvent.click(canvas.getByRole("button", { name: "Replace token" }));
		await expect(input).toHaveAttribute("type", "password");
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
		await userEvent.type(input, "replacement-token{Enter}");
		await waitFor(async () => expect(input).toHaveValue(""));
	},
});

const GITLAB_EXPIRES_AT = daysAfter(5);

export const GitLabExpiryDate = meta.story({
	args: {
		providerLabel: "GitLab",
		tokenExpiresAt: GITLAB_EXPIRES_AT,
		tokenExpiryCheckedAt: new Date(STORY_NOW),
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(`The token expires on ${formatCalendarDate(GITLAB_EXPIRES_AT)}.`),
		).toBeVisible();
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
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load the token expiry.")).toBeVisible();
		await expect(canvas.getByLabelText("New access token")).toBeEnabled();
	},
});

export const ConfirmAccess = meta.story({
	render: (args) => (
		<CredentialChallenge returnFocusId={SCM_CONNECTION_HEADING_ID}>
			{(ask) => (
				<WorkspaceScmTokenSettings
					{...args}
					onSave={async () => {
						ask();
						return false;
					}}
				/>
			)}
		</CredentialChallenge>
	),
	play: async ({ canvas }) => {
		await userEvent.type(canvas.getByLabelText("New personal access token"), "example-token");
		await userEvent.click(canvas.getByRole("button", { name: "Replace token" }));
		await expectCredentialChallenge();
	},
});
