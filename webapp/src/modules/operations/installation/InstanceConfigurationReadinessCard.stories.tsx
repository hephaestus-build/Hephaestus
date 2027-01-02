import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import type { ConfigurationFact } from "@/api/types.gen";

import { InstanceConfigurationReadinessCard } from "./InstanceConfigurationReadinessCard";

const onRetry = fn();
const GUIDE = "https://docs.hephaestus.build/admin/configuration-readiness";

function fact(
	id: string,
	subject: string,
	anchor: string,
	overrides: Partial<ConfigurationFact> = {},
): ConfigurationFact {
	return {
		id,
		subject,
		roles: ["SERVER"],
		requirement: "REQUIRED",
		status: "SATISFIED",
		explanation: `${subject} is checked.`,
		documentationUrl: `${GUIDE}#${anchor}`,
		...overrides,
	};
}

const satisfied = [
	fact("database.url", "spring.datasource.url", "database", {
		roles: ["SERVER"],
		explanation: "A PostgreSQL JDBC URL is required.",
	}),
	fact("external.base-url", "hephaestus.host-url", "external-url", {
		explanation: "A root HTTPS origin without credentials, query, or fragment is required.",
	}),
	fact("github.webhook-secret", "hephaestus.integration.github.webhook-secret", "webhooks", {
		roles: ["SERVER"],
		explanation: "A webhook secret of at least 32 printable ASCII characters is required.",
	}),
];

const emailNotConfigured = fact("notification.email", "spring.mail.host", "email", {
	requirement: "OPTIONAL",
	status: "NOT_CONFIGURED",
	explanation:
		"Email is optional. If you set a mail server host, hephaestus.email.from must name the sender address.",
});

const noLoginProvider = fact("auth.login-provider", "login-provider capability", "login", {
	status: "ACTION_REQUIRED",
	explanation: "At least one enabled sign-in provider is required.",
});

const notApplicable = fact(
	"llm.proxy-egress",
	"hephaestus.llm.egress.allow-loopback",
	"model-connections",
	{
		roles: ["SERVER"],
		status: "NOT_APPLICABLE",
		explanation: "Loopback LLM provider egress must be disabled in production.",
	},
);

const meta = preview.meta({
	component: InstanceConfigurationReadinessCard,
	parameters: { layout: "padded" },
	args: {
		state: {
			status: "ready",
			facts: [...satisfied, noLoginProvider, emailNotConfigured, notApplicable],
		},
	},
});

/** A missing required setting leads the optional and passed settings. */
export const ActionRequired = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("1 setting needs action. 1 setting not configured."),
		).toBeVisible();
		const [first] = canvas.getAllByRole("code");
		await expect(first).toHaveTextContent("login-provider capability");
		await expect(
			canvas.getByRole("link", { name: /Read the guide for login-provider capability/u }),
		).toHaveAttribute("href", `${GUIDE}#login`);
		// The page's `<h1>` sits above this card, so each status group is a level-2 heading.
		await expect(canvas.getAllByRole("heading", { level: 2 })).not.toHaveLength(0);
		await expect(canvas.queryAllByRole("heading", { level: 3 })).toHaveLength(0);
	},
});

export const AllSatisfied = meta.story({
	args: { state: { status: "ready", facts: satisfied } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("Every check that applies to this instance passes."),
		).toBeVisible();
		await expect(canvas.queryByText("Action required")).toBeNull();
		// Folded, but one press away.
		await expect(canvas.queryByText("spring.datasource.url")).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: /Passed/u }));
		await expect(canvas.getByText("spring.datasource.url")).toBeVisible();
	},
});

/** An absent optional setting is optional, never a failure. */
export const OptionalNotConfigured = meta.story({
	args: {
		state: { status: "ready", facts: [...satisfied, emailNotConfigured] },
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				"Every check that applies to this instance passes. 1 setting not configured.",
			),
		).toBeVisible();
		await expect(canvas.queryByText("Action required")).toBeNull();
		await expect(canvas.getAllByText("Optional")).toHaveLength(1);
		await expect(canvas.getByText("spring.mail.host")).toBeVisible();
	},
});

/** A failed refresh keeps the last facts on screen and says they may be out of date. */
export const RefreshFailed = meta.story({
	args: {
		state: {
			status: "ready",
			facts: satisfied,
			refreshFailure: { error: new Error("Network Error"), onRetry, pending: false },
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				"We could not refresh the results. You’re seeing the last successful check.",
			),
		).toBeVisible();
		await expect(
			canvas.getByText("Every check that applies to this instance passes."),
		).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: /retry/iu }));
		await expect(onRetry).toHaveBeenCalledOnce();
	},
});

export const RefreshRetrying = meta.story({
	args: {
		state: {
			status: "ready",
			facts: satisfied,
			refreshFailure: { error: { status: 503 }, onRetry, pending: true },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Retrying…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(
			canvas.getByText("Every check that applies to this instance passes."),
		).toBeVisible();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
});

export const Empty = meta.story({
	args: { state: { status: "empty" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No configuration checks reported")).toBeVisible();
	},
});

/** The last read reported no checks and the refresh failed: both facts are stated. */
export const EmptyRefreshFailed = meta.story({
	args: {
		state: {
			status: "empty",
			refreshFailure: { error: { status: 503 }, onRetry, pending: false },
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				"We could not refresh the results. You’re seeing the last successful check.",
			),
		).toBeVisible();
		await expect(canvas.getByText("No configuration checks reported")).toBeVisible();
	},
});

/** A refused read shows no facts and offers no retry that would be refused again. */
export const Refused = meta.story({
	args: { state: { pending: false, status: "error", error: { status: 403 }, onRetry } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Configuration readiness is unavailable")).toBeVisible();
		await expect(canvas.getByText(/ask a workspace admin or instance admin/iu)).toBeVisible();
		await expect(canvas.queryByRole("button", { name: /retry/iu })).toBeNull();
	},
});

export const Unavailable = meta.story({
	args: { state: { pending: false, status: "error", error: new Error("Network Error"), onRetry } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Configuration readiness is unavailable")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: /retry/iu }));
		await expect(onRetry).toHaveBeenCalledOnce();
	},
});

export const OnAPhone = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvasElement }) => {
		await expect(canvasElement.scrollWidth).toBeLessThanOrEqual(canvasElement.clientWidth);
	},
});

/**
 * A newer server can report statuses or a requirement that this build does not know. Those facts share
 * one open group, named Unknown, so no setting goes missing, and the summary claims no pass.
 */
export const UnrecognizedStatus = meta.story({
	args: {
		state: {
			status: "ready",
			facts: [
				...satisfied,
				fact("sandbox.runtime", "hephaestus.sandbox.runtime", "sandbox", {
					status: "DEPRECATED_SETTING",
					requirement: "TRANSITIONAL",
				}),
				fact("mail.relay", "hephaestus.mail.relay", "mail", { status: "MIGRATING" }),
			],
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				"2 settings have a status that this version of Hephaestus does not recognize.",
			),
		).toBeVisible();
		await expect(canvas.queryByText(/Every check that applies/u)).toBeNull();
		await expect(canvas.getAllByRole("button", { name: /Unknown/u })).toHaveLength(1);
		await expect(canvas.getByText("hephaestus.sandbox.runtime")).toBeVisible();
		await expect(canvas.getByText("hephaestus.mail.relay")).toBeVisible();
	},
});
