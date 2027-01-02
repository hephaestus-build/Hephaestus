import { expect, fn, userEvent, waitFor } from "storybook/test";
import preview from "#.storybook/preview";
import {
	CredentialChallenge,
	expectCredentialChallenge,
} from "@/app/credential-confirmation-example";
import { exampleReference } from "@/stories/integrations/test-data";

import { formatCalendarDate } from "@/lib/dates";
import { STORY_NOW, daysAfter, hoursBefore } from "@/stories/story-clock";

import { WorkspaceConnectionStateNotice } from "./WorkspaceConnectionStateNotice";
import {
	SCM_CONNECTION_HEADING_ID,
	WorkspaceRepositoryTokenSettings,
} from "./WorkspaceRepositoryTokenSettings";

const github = {
	kind: "GITHUB",
	displayName: "GitHub",
	nextAction: "SYNC",
	reference: exampleReference({
		kind: "tool",
		provider: "GITHUB",
		id: "7",
		title: "GitHub",
		place: exampleReference({ kind: "account", provider: "GITHUB", id: "1", title: "acme" }),
	}),
} as const;
const gitlab = {
	kind: "GITLAB",
	displayName: "GitLab",
	nextAction: "SYNC",
	reference: exampleReference({
		kind: "tool",
		provider: "GITLAB",
		id: "9",
		host: "code.example.org:8443",
		title: "GitLab",
		place: exampleReference({
			kind: "team",
			provider: "GITLAB",
			id: "2",
			title: "acme/coursework",
		}),
	}),
} as const;
const meta = preview.meta({
	component: WorkspaceRepositoryTokenSettings,
	parameters: { layout: "padded" },
	args: {
		entry: github,
		pending: false,
		error: null,
		onSave: fn(async () => true),
	},
});

/** A token that works is one row. */
export const Empty = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Replace token" })).toBeEnabled();
		await expect(canvas.queryByLabelText("New personal access token")).toBeNull();
	},
});

/** The same button opens the form and closes it, so focus stays on it. */
export const OpenedAndCanceled = meta.story({
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Replace token" }));
		const cancel = canvas.getByRole("button", { name: "Cancel" });
		await expect(cancel).toHaveFocus();
		await expect(canvas.getByLabelText("New personal access token")).toHaveAttribute(
			"type",
			"password",
		);
		await expect(canvas.getByRole("button", { name: "Replace token" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await userEvent.type(canvas.getByLabelText("New personal access token"), "draft");
		await userEvent.click(cancel);
		await expect(canvas.queryByLabelText("New personal access token")).toBeNull();
		const open = canvas.getByRole("button", { name: "Replace token" });
		await expect(open).toHaveFocus();
		await userEvent.click(open);
		await expect(canvas.getByLabelText("New personal access token")).toHaveValue("");
	},
});

export const ReconnectGitLab = meta.story({
	args: { entry: { ...gitlab, nextAction: "RECONNECT" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/to the GitLab group/u)).toHaveTextContent(
			/GitLab group acme\/coursework with/u,
		);
		await expect(canvas.getByRole("heading", { name: "Access token" })).toBeVisible();
		await expect(canvas.getByLabelText("New access token")).toBeEnabled();
		await expect(canvas.getByRole("button", { name: "Reconnect GitLab" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(canvas.queryByText("Token expiration date not yet available.")).toBeNull();
	},
});

/** A token connection reads only the repositories that an admin adds, so the card says to add them again. */
export const ReconnectGitHub = meta.story({
	args: { entry: { ...github, nextAction: "RECONNECT" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Personal access token" })).toBeVisible();
		await expect(canvas.getByText(/to the GitHub account/u)).toHaveTextContent(
			/GitHub account acme with/u,
		);
		await expect(canvas.getByText(/add each repository to monitor again/u)).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Reconnect GitHub" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

export const ReconnectGitHubError = meta.story({
	args: { entry: { ...github, nextAction: "RECONNECT" }, error: {} },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Couldn’t reconnect GitHub. Try again.")).toBeVisible();
	},
});

export const ReconnectingGitLab = meta.story({
	args: { entry: { ...gitlab, nextAction: "RECONNECT" }, pending: true },
});

export const ReconnectGitLabError = meta.story({
	args: {
		entry: { ...gitlab, nextAction: "RECONNECT" },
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
	args: { entry: gitlab, mustReplace: true },
	globals: { viewport: { value: "reflow" } },
	render: (args) => (
		<div className="space-y-4">
			<WorkspaceConnectionStateNotice
				entry={args.entry}
				problem={{ type: "CREDENTIAL_UNREADABLE", action: "REPLACE_TOKEN" }}
			/>
			<WorkspaceRepositoryTokenSettings {...args} />
		</div>
	),
	play: async ({ canvas }) => {
		canvas.getByText("The stored token cannot be read");
		await expect(canvas.getByLabelText("New access token")).toBeEnabled();
	},
});

const GITHUB_EXPIRY_UNKNOWN =
	"Hephaestus can’t show this token’s expiration date. Check the token on GitHub and replace it if it has expired or been revoked.";

/** A check time without an expiry date proves "no expiry" only for GitLab. */
export const GitHubExpiryUnknown = meta.story({
	args: { tokenExpiryCheckedAt: hoursBefore(2) },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(GITHUB_EXPIRY_UNKNOWN)).toBeVisible();
		await expect(canvas.queryByText("This token doesn’t expire.")).toBeNull();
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
		await expect(canvas.getByText("Couldn’t load the token’s expiration date.")).toBeVisible();
		await expect(canvas.queryByText(GITHUB_EXPIRY_UNKNOWN)).toBeNull();
	},
});

export const UnreadableGitHubToken = meta.story({
	args: { mustReplace: true },
	globals: { viewport: { value: "reflow" } },
	render: (args) => (
		<div className="space-y-4">
			<WorkspaceConnectionStateNotice
				entry={args.entry}
				problem={{ type: "CREDENTIAL_UNREADABLE", action: "REPLACE_TOKEN" }}
			/>
			<WorkspaceRepositoryTokenSettings {...args} />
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

/** The form closes with the replacement, and focus goes back to the button that opened it. */
export const SuccessfulReplacement = meta.story({
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Replace token" }));
		await userEvent.type(
			canvas.getByLabelText("New personal access token"),
			"replacement-token{Enter}",
		);
		await waitFor(async () =>
			expect(canvas.queryByLabelText("New personal access token")).toBeNull(),
		);
		await waitFor(async () =>
			expect(canvas.getByRole("button", { name: "Replace token" })).toHaveFocus(),
		);
	},
});

const GITLAB_EXPIRES_AT = daysAfter(5);

export const GitLabExpiryDate = meta.story({
	args: {
		entry: gitlab,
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
	args: { entry: gitlab, tokenExpiryCheckedAt: new Date(STORY_NOW) },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This token doesn’t expire.")).toBeVisible();
	},
});

export const LoadingGitLabExpiry = meta.story({
	args: { entry: gitlab, isLoadingTokenMetadata: true },
});
export const GitLabExpiryError = meta.story({
	args: { entry: gitlab, tokenMetadataError: new Error("Unavailable") },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Couldn’t load the token’s expiration date.")).toBeVisible();
	},
});

export const ConfirmAccess = meta.story({
	render: (args) => (
		<CredentialChallenge returnFocusId={SCM_CONNECTION_HEADING_ID}>
			{(ask) => (
				<WorkspaceRepositoryTokenSettings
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
		await userEvent.click(canvas.getByRole("button", { name: "Replace token" }));
		await userEvent.type(canvas.getByLabelText("New personal access token"), "example-token");
		await userEvent.click(canvas.getByRole("button", { name: "Replace token" }));
		await expectCredentialChallenge();
	},
});
