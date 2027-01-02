import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { ApplyAlertUpdate, expectAlertUpdate } from "@/stories/alert-update";

import { daysBefore } from "@/stories/story-clock";

import { WorkspaceConnectionStateNotice } from "./WorkspaceConnectionStateNotice";

/**
 * The one place the problem that the server reports for an ACTIVE connection is explained.
 *
 * Every integration shares this component, so a problem reads identically wherever it appears.
 */
const meta = preview.meta({
	component: WorkspaceConnectionStateNotice,
	parameters: { layout: "padded" },
	args: { entry: { displayName: "Slack", kind: "SLACK" } },
});

export const AppUnavailable = meta.story({
	args: { entry: { displayName: "Slack", kind: "SLACK", noActionReason: "APP_UNAVAILABLE" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The Slack app is unavailable")).toBeVisible();
		await expect(canvas.getByText(/allow the same app/u)).toBeVisible();
	},
});

/** An admin chose the pause, so it is not a warning. */
export const Paused = meta.story({
	args: { entry: { displayName: "Slack", kind: "SLACK", noActionReason: "PAUSED" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Slack is paused")).toBeVisible();
		await expect(canvas.getByText(/can still take back its own comments/u)).toBeVisible();
	},
});

const GITLAB = { entry: { displayName: "GitLab", kind: "GITLAB" } };

/** No webhook of the connection is confirmed, so it is live but changes wait for a sync. */
export const WebhookUnavailable = meta.story({
	args: {
		...GITLAB,
		problem: { type: "WEBHOOK_UNAVAILABLE", action: "GRANT_WEBHOOK_ACCESS" },
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("New work shows only after a sync")).toBeVisible();
		await expect(canvas.getByText(/maintainer role on its projects/iu)).toBeVisible();
	},
});

/** Only the webhooks of these projects are not confirmed. The other projects show their changes at once. */
export const WebhookUnavailableForSomeProjects = meta.story({
	args: {
		...GITLAB,
		problem: {
			type: "WEBHOOK_UNAVAILABLE",
			action: "GRANT_WEBHOOK_ACCESS",
			since: daysBefore(1),
			projects: ["acme/api", "acme/web"],
		},
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("New work in some projects shows only after a sync"),
		).toBeVisible();
		const notice = canvas.getByRole("status");
		await expect(notice).toHaveTextContent("the webhooks of 2 projects: acme/api and acme/web.");
		await expect(notice).toHaveTextContent("Maintainer role on these projects");
	},
});

export const WebhookUnavailableForOneProject = meta.story({
	args: {
		...GITLAB,
		problem: {
			type: "WEBHOOK_UNAVAILABLE",
			action: "GRANT_WEBHOOK_ACCESS",
			projects: ["acme/api"],
		},
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("New work in 1 project shows only after a sync")).toBeVisible();
		const notice = canvas.getByRole("status");
		await expect(notice).toHaveTextContent("the webhook of 1 project: acme/api.");
		await expect(notice).toHaveTextContent("Maintainer role on this project");
	},
});

/** Outline has no groups and no projects, so the repair names the key. */
export const OutlineWebhookUnavailable = meta.story({
	args: {
		entry: { displayName: "Outline", kind: "OUTLINE" },
		problem: { type: "WEBHOOK_UNAVAILABLE", action: "GRANT_WEBHOOK_ACCESS" },
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/can manage webhooks in Outline/u)).toBeVisible();
	},
});

/** A long list names the first projects and counts the others. */
export const WebhookUnavailableForManyProjects = meta.story({
	args: {
		...GITLAB,
		problem: {
			type: "WEBHOOK_UNAVAILABLE",
			action: "GRANT_WEBHOOK_ACCESS",
			projects: Array.from({ length: 12 }, (_, index) => `acme/platform/service-${index + 1}`),
		},
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent(
			"the webhooks of 12 projects: acme/platform/service-1, acme/platform/service-2, acme/platform/service-3 and 9 more.",
		);
	},
});

export const WebhookConnectionError = meta.story({
	args: { ...GITLAB, problem: { type: "WEBHOOK_CONNECTION_ERROR", action: "ASK_OPERATOR" } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/certificate chain/iu)).toBeVisible();
		await expect(canvas.getByText(/ask your instance operator/iu)).toBeVisible();
	},
});

export const WebhookHttpError = meta.story({
	args: { ...GITLAB, problem: { type: "WEBHOOK_HTTP_ERROR", action: "ASK_OPERATOR" } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/error status/iu)).toBeVisible();
	},
});

/** The hook of a copied or moved server. A move needs a confirmation, and only an unused webhook is deleted. */
export const WebhookAtOtherAddress = meta.story({
	args: {
		entry: { displayName: "Outline", kind: "OUTLINE" },
		problem: {
			type: "WEBHOOK_AT_OTHER_ADDRESS",
			action: "ASK_OPERATOR",
			since: daysBefore(1),
		},
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("New work shows only after a sync")).toBeVisible();
		const notice = canvas.getByText(/webhook in Outline sends its events/iu);
		await expect(notice).toHaveTextContent("ask an instance admin to confirm the move");
		await expect(notice).toHaveTextContent(
			"no other Hephaestus uses the webhook, delete it in Outline",
		);
	},
});

export const DeliveryRecovers = meta.story({
	args: { ...GITLAB, problem: { type: "WEBHOOK_HTTP_ERROR", action: "ASK_OPERATOR" } },
	render: (args) => (
		<ApplyAlertUpdate>
			{(updated) => (
				<WorkspaceConnectionStateNotice {...args} problem={updated ? undefined : args.problem} />
			)}
		</ApplyAlertUpdate>
	),
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText(/failed webhook delivery/iu)).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Apply update" }));
		await expect(canvas.queryByText(/failed webhook delivery/iu)).not.toBeInTheDocument();
	},
});

/** The app is suspended at GitHub while the connection is still ACTIVE here. */
export const ProviderSuspended = meta.story({
	args: {
		entry: { displayName: "GitHub", kind: "GITHUB" },
		problem: { type: "PROVIDER_SUSPENDED", action: "RESTORE_AT_PROVIDER", since: daysBefore(1) },
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The app is suspended in GitHub")).toBeVisible();
		await expect(canvas.getByText(/unsuspend the app in GitHub/iu)).toBeVisible();
	},
});

/** GitHub gives the app no token, although nobody suspended it. */
export const ProviderRefused = meta.story({
	args: {
		entry: { displayName: "GitHub", kind: "GITHUB" },
		problem: { type: "PROVIDER_REFUSED", action: "ASK_OPERATOR", since: daysBefore(1) },
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("GitHub refuses the Hephaestus app")).toBeVisible();
		await expect(
			canvas.getByText(/check that the organization or account allows the app/iu),
		).toBeVisible();
		await expect(canvas.getByText(/ask your instance operator/iu)).toBeVisible();
	},
});

export const CredentialRefused = meta.story({
	args: {
		...GITLAB,
		problem: { type: "CREDENTIAL_REFUSED", action: "REPLACE_TOKEN", since: daysBefore(2) },
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("GitLab no longer accepts this token")).toBeVisible();
		await expect(canvas.getByText(/enter a new token under access token/iu)).toBeVisible();
		await expect(canvas.getByRole("status")).toHaveTextContent(/Found 2 days ago/u);
	},
});

/** Outline calls its credential an API key, and its page has another field for it. */
export const OutlineKeyRefused = meta.story({
	args: {
		entry: { displayName: "Outline", kind: "OUTLINE" },
		problem: { type: "CREDENTIAL_REFUSED", action: "REPLACE_TOKEN" },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Outline no longer accepts this API key")).toBeVisible();
		await expect(canvas.getByText(/Enter a new key under API key\./u)).toBeVisible();
		// The server has no record of the time, so the notice names none.
		await expect(canvas.queryByText(/found/iu)).not.toBeInTheDocument();
	},
});

/** The notice does not say which workspace, because this admin may not know it. */
export const CredentialShared = meta.story({
	args: {
		...GITLAB,
		problem: { type: "CREDENTIAL_SHARED", action: "REPLACE_TOKEN", since: daysBefore(1) },
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Another workspace uses the same token")).toBeVisible();
		await expect(
			canvas.getByText(/create a separate token for this workspace in GitLab/iu),
		).toBeVisible();
	},
});

export const CredentialExpiring = meta.story({
	args: {
		...GITLAB,
		problem: { type: "CREDENTIAL_EXPIRING", action: "REPLACE_TOKEN", since: daysBefore(1) },
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The GitLab token is about to expire")).toBeVisible();
		await expect(canvas.getByText(/could not renew it/iu)).toBeVisible();
	},
});

/** A newer server can report a problem that this build does not know. */
export const UnknownProblem = meta.story({
	args: { ...GITLAB, problem: { type: "CREDENTIAL_LOST", action: "CALL_SUPPORT" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("GitLab needs attention")).toBeVisible();
		await expect(canvas.getByRole("status")).not.toHaveTextContent("undefined");
	},
});

/**
 * The credential was written with a key the server no longer has. The connection is ACTIVE, so this
 * is the only notice; it says what happened and what replaces the token.
 */
export const CredentialUnreadable = meta.story({
	args: {
		problem: { type: "CREDENTIAL_UNREADABLE", action: "RECONNECT", since: daysBefore(2) },
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("The stored token cannot be read")).toBeVisible();
		await expect(canvas.getByText(/reconnect slack to get a new token/iu)).toBeVisible();
		// Restoring a key is the operator's work, so the notice opens the procedure in the admin guide.
		const guide = canvas.getByRole("link", {
			name: "restore the key that encrypted the token (opens in a new tab)",
		});
		await expect(guide).toHaveAttribute(
			"href",
			expect.stringMatching(
				/\/admin\/credential-key-rotation#a-credential-the-running-key-cannot-read$/u,
			),
		);
		await userEvent.tab();
		await expect(guide).toHaveFocus();
	},
});

/** For an action that is the operator's, or that this build does not know: the notice sends the admin to the operator once. */
export const CredentialUnreadableForOperator = meta.story({
	args: {
		entry: { displayName: "GitHub", kind: "GITHUB" },
		problem: { type: "CREDENTIAL_UNREADABLE", action: "ASK_OPERATOR", since: daysBefore(2) },
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		const notice = canvas.getByRole("status");
		await expect(notice).toHaveTextContent(
			"Ask your instance operator to restore the key that encrypted the token",
		);
		await expect(notice.textContent.match(/instance operator/giu)).toHaveLength(1);
	},
});

/** Slack is turned off, so the page has no Reconnect: the notice says when a repair is possible. */
export const CredentialRefusedWhileNotEnabled = meta.story({
	args: {
		notEnabled: true,
		problem: { type: "CREDENTIAL_REFUSED", action: "RECONNECT", since: daysBefore(2) },
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		const notice = canvas.getByRole("status");
		await expect(notice).toHaveTextContent("Slack did not confirm this token");
		await expect(notice).toHaveTextContent(
			"The connection can be repaired after Slack is enabled on this instance.",
		);
		await expect(notice).not.toHaveTextContent(/reconnect/iu);
	},
});

/** The key matters only once Slack is on again, so the notice does not send the admin to the operator for it yet. */
export const CredentialUnreadableWhileNotEnabled = meta.story({
	args: {
		notEnabled: true,
		problem: { type: "CREDENTIAL_UNREADABLE", action: "RECONNECT", since: daysBefore(2) },
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		const notice = canvas.getByRole("status");
		await expect(notice).toHaveTextContent("The stored token cannot be read");
		await expect(notice).toHaveTextContent("after Slack is enabled on this instance");
		await expect(notice).not.toHaveTextContent(/instance operator|reconnect/iu);
	},
});

/** A healthy connection keeps a region ready for a problem, and shows nothing. */
export const Healthy = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toBeEmptyDOMElement();
	},
});

export const ProblemAppears = meta.story({
	args: { ...GITLAB, problem: { type: "CREDENTIAL_REFUSED", action: "REPLACE_TOKEN" } },
	render: (args) => (
		<ApplyAlertUpdate>
			{(updated) => (
				<WorkspaceConnectionStateNotice {...args} problem={updated ? args.problem : undefined} />
			)}
		</ApplyAlertUpdate>
	),
	play: async ({ canvas, userEvent }) => {
		await expectAlertUpdate(canvas, "GitLab no longer accepts this token", async () =>
			userEvent.click(canvas.getByRole("button", { name: "Apply update" })),
		);
	},
});
