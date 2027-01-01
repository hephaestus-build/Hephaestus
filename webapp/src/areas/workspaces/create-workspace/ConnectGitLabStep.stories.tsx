import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { withWizardReducer, withWizardState } from "@/stories/workspace-wizard";
import { ConnectGitLabStep } from "./ConnectGitLabStep";

const serverUrl = "https://gitlab.example.com";

/**
 * The first step of a new GitLab connection. It takes an access token, and its one button asks the
 * route to check it and to read the groups.
 */
const meta = preview.meta({
	component: ConnectGitLabStep,
	args: { onCheck: fn() },
	parameters: { layout: "centered" },
	decorators: [
		withWizardState({ step: 1, serverUrl }),
		(Story) => (
			<div className="w-96 max-w-full">
				<Story />
			</div>
		),
	],
});

/** Empty initial state — no token entered yet. */
export const Default = meta.story();

/** A token that is not checked yet. */
export const Filled = meta.story({
	decorators: [
		withWizardState({
			step: 1,
			serverUrl,
			accessToken: "glpat-abc123def456",
		}),
	],
});

/** Enter in the field checks the token, as the button of the step does, and hides a token that was shown. */
export const EnterChecksAndHides = meta.story({
	decorators: [withWizardReducer({ step: 1, serverUrl })],
	play: async ({ args, canvas, userEvent }) => {
		const token = canvas.getByLabelText("Access token");
		await userEvent.click(token);
		await userEvent.paste(" glpat-abc123def456 ");
		const show = canvas.getByRole("button", { name: "Show token" });
		await userEvent.click(show);
		await expect(token).toHaveAttribute("type", "text");
		// A press with the pointer keeps the person in the field, so typing goes on.
		await expect(token).toHaveFocus();

		await userEvent.keyboard("{Enter}");

		await expect(args.onCheck).toHaveBeenCalledOnce();
		await expect(args.onCheck).toHaveBeenCalledWith({
			accessToken: "glpat-abc123def456",
			serverUrl,
		});
		await expect(token).toHaveAttribute("type", "password");
		await expect(show).toHaveAttribute("aria-pressed", "false");
	},
});

/** A check without a token, or with only spaces, says what is missing and moves focus to the field. */
export const EmptyToken = meta.story({
	decorators: [withWizardReducer({ step: 1, serverUrl })],
	play: async ({ args, canvas, userEvent }) => {
		const token = canvas.getByLabelText("Access token");
		await userEvent.click(canvas.getByRole("button", { name: "Next" }));
		await expect(canvas.getByText("Enter an access token")).toBeVisible();
		await expect(token).toHaveFocus();
		await expect(token).toHaveAttribute("aria-invalid", "true");

		await userEvent.type(token, "  {Enter}");
		await expect(canvas.getByText("Enter an access token")).toBeVisible();
		await expect(args.onCheck).not.toHaveBeenCalled();

		await userEvent.click(token);
		await userEvent.paste("glpat-abc123def456");
		await expect(canvas.queryByText("Enter an access token")).not.toBeInTheDocument();
	},
});

/** GitLab does not accept the token: the title says so, and the text says what to check. */
export const TokenRefused = meta.story({
	args: {
		checkError: {
			status: 422,
			detail:
				"GitLab does not accept this token. Check that you copied all of it and that it has not expired, then try again.",
		},
	},
	decorators: [withWizardState({ step: 1, serverUrl, accessToken: "glpat-abc123def456" })],
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent(
			/Token not accepted.*GitLab does not accept this token/u,
		);
	},
});

/** GitLab limits requests: the token is not blamed, and the text names the wait. */
export const GitLabLimitsRequests = meta.story({
	args: {
		checkError: {
			status: 503,
			detail: "GitLab limits requests at the moment. Try again in 2 minutes.",
		},
	},
	decorators: [withWizardState({ step: 1, serverUrl, accessToken: "glpat-abc123def456" })],
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent(
			/Couldn’t check that token.*Try again in 2 minutes/u,
		);
		await expect(canvas.queryByText("Token not accepted")).toBeNull();
	},
});

/** The check is under way: the button says so, and neither it nor Enter sends a second check. */
export const Checking = meta.story({
	args: { checking: true },
	decorators: [
		withWizardState({
			step: 1,
			serverUrl,
			accessToken: "glpat-abc123def456",
		}),
	],
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.type(canvas.getByLabelText("Access token"), "{Enter}");
		await userEvent.click(canvas.getByRole("button", { name: "Checking token…" }));
		await expect(args.onCheck).not.toHaveBeenCalled();
	},
});

/** GitLab did not answer the last check of this token, which says nothing about the token. */
export const Unreachable = meta.story({
	args: {
		checkError: {
			status: 502,
			detail: "GitLab did not answer the token check. Try again in a moment.",
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent(
			/Couldn’t check that token.*GitLab did not answer/u,
		);
	},
	decorators: [
		withWizardState({
			step: 1,
			serverUrl,
			accessToken: "glpat-abc123def456",
		}),
	],
});

/** The server turned the check away because this account checked too often; its words name the wait. */
export const RateLimited = meta.story({
	args: {
		checkError: { status: 429, detail: "Too many requests. Wait 420 seconds, then try again." },
	},
	decorators: [
		withWizardState({
			step: 1,
			serverUrl,
			accessToken: "glpat-abc123def456",
		}),
	],
});

/** GitLab accepted the token, and its groups are on their way. */
export const LoadingGroups = meta.story({
	args: { loadingGroups: true },
	decorators: [withWizardState({ step: 1, serverUrl, accessToken: "glpat-abc123def456" })],
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Loading groups…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/** The groups of an accepted token did not load. The token stays, and the button asks again. */
export const GroupsFailed = meta.story({
	args: { groupsError: { status: 503, detail: "GitLab is not available." } },
	decorators: [withWizardState({ step: 1, serverUrl, accessToken: "glpat-abc123def456" })],
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent(
			/Couldn’t load your groups.*GitLab is not available/u,
		);
		await expect(canvas.getByRole("button", { name: "Next" })).toBeEnabled();
	},
});
