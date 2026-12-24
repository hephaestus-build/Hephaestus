import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { ConnectGitLabStep } from "./ConnectGitLabStep";
import { withWizardReducer, withWizardState } from "./stories-utils";

const serverUrl = "https://gitlab.example.com";

/**
 * Connection step in the GitLab workspace creation wizard.
 * Shows the GitLab instance the server reads from and collects an access token for it,
 * asks the route to check it, and shows the answer.
 */
const meta = preview.meta({
	component: ConnectGitLabStep,
	args: { onValidate: fn() },
	parameters: {
		layout: "centered",
		docs: {
			description: {
				component:
					"First step of the GitLab wizard. Checks the access token through the route's tokenValidation request.",
			},
		},
	},
	decorators: [
		withWizardState({ step: 1, serverUrl }),
		(Story) => (
			<div className="w-96">
				<Story />
			</div>
		),
	],
	tags: ["autodocs"],
});

/** Empty initial state — no token entered yet. */
export const Default = meta.story();

/** User has entered a token but hasn't validated yet. */
export const FilledNotValidated = meta.story({
	decorators: [
		withWizardState({
			step: 1,
			serverUrl,
			accessToken: "glpat-abc123def456",
		}),
	],
});

/** Enter in the field checks the token, as the button does, and hides a token that was shown. */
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

		await expect(args.onValidate).toHaveBeenCalledOnce();
		await expect(args.onValidate).toHaveBeenCalledWith({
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
		const validate = canvas.getByRole("button", { name: "Validate token" });
		await userEvent.click(validate);
		await expect(canvas.getByText("Enter an access token")).toBeVisible();
		await expect(token).toHaveFocus();
		await expect(token).toHaveAttribute("aria-invalid", "true");

		await userEvent.type(token, "  {Enter}");
		await expect(canvas.getByText("Enter an access token")).toBeVisible();
		await expect(args.onValidate).not.toHaveBeenCalled();

		await userEvent.click(token);
		await userEvent.paste("glpat-abc123def456");
		await expect(canvas.queryByText("Enter an access token")).not.toBeInTheDocument();
	},
});

/** Token validated successfully — shows green success alert with username. */
export const TokenValid = meta.story({
	decorators: [
		withWizardState({
			step: 1,
			serverUrl,
			accessToken: "glpat-abc123def456",
			tokenValidationResult: { username: "admin", userId: 42 },
		}),
	],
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
		await expect(canvas.queryByText("Token valid")).toBeNull();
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
			/We could not check that token.*Try again in 2 minutes/u,
		);
		await expect(canvas.queryByText("Token not accepted")).toBeNull();
	},
});

/** The check is under way: the button shows a spinner and sends no second check. */
export const Validating = meta.story({
	args: { validating: true },
	decorators: [
		withWizardState({
			step: 1,
			serverUrl,
			accessToken: "glpat-abc123def456",
		}),
	],
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.type(canvas.getByLabelText("Access token"), "{Enter}");
		await userEvent.click(canvas.getByRole("button", { name: "Validate token" }));
		await expect(args.onValidate).not.toHaveBeenCalled();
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
			/We could not check that token.*GitLab did not answer/u,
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
