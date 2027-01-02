import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";
import type { AppProvider, IntegrationApp } from "@/api/types.gen";
import { IntegrationAppsCard } from "./IntegrationAppsCard";

const slack = {
	kind: "SLACK",
	serverUrls: ["https://slack.com"],
	scopes: ["chat:write"],
	optionalScopes: ["channels:history"],
	signingSecret: true,
} satisfies AppProvider;
const outline = {
	kind: "OUTLINE",
	serverUrls: ["https://docs.example.org", "https://notes.example.org"],
	scopes: ["read"],
	optionalScopes: [],
	signingSecret: false,
} satisfies AppProvider;
const app = {
	id: "d20864ad-586b-421c-bd85-b80a24cd0727",
	version: 2,
	kind: "SLACK",
	serverUrl: "https://slack.com",
	clientId: "170.400",
	nativeAppId: "A123",
	clientSecretSetAt: new Date("2026-01-02T00:00:00Z"),
	signingSecretSetAt: new Date("2026-01-02T00:00:00Z"),
	enabled: true,
	connectionCount: 1,
	signInCount: 0,
	linkedAccountCount: 0,
	connections: [{ workspaceId: 43, connectionId: 7 }],
	scopes: ["chat:write"],
} satisfies IntegrationApp;
const ready = { status: "ready" as const, apps: [app], providers: [slack, outline] };
const meta = preview.meta({
	component: IntegrationAppsCard,
	args: {
		scope: "organization",
		state: ready,
		pending: false,
		onSave: fn(async () => true),
		onDismissError: fn(),
	},
	parameters: { layout: "padded" },
});
export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const Unavailable = meta.story({
	args: {
		state: { status: "error", error: new Error("Unavailable"), onRetry: fn(), pending: false },
	},
});
export const NoApps = meta.story({ args: { state: { ...ready, apps: [] } } });
export const NoProviders = meta.story({
	args: { state: { status: "ready", apps: [], providers: [] } },
});
export const Pending = meta.story({ args: { pending: true } });
export const Refused = meta.story({
	args: { error: "The app changed. Reload the page and try again." },
});
export const Organization = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Disable" }));
		const dialog = within(await screen.findByRole("alertdialog"));
		await expect(dialog.getByText(/One connection will stop/u)).toBeVisible();
		await expect(dialog.getByText("Workspace 43, connection 7")).toBeVisible();
		await userEvent.click(dialog.getByRole("button", { name: "Disable app" }));
		await expect(args.onSave).toHaveBeenCalledWith({
			mode: "update",
			id: app.id,
			body: { version: 2, enabled: false },
		});
	},
});
export const InUse = meta.story({
	args: { state: { ...ready, apps: [{ ...app, signInCount: 1, linkedAccountCount: 12 }] } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("1 connection · 1 sign-in method · 12 linked accounts"),
		).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Remove" })).toBeNull();
	},
});
export const Remove = meta.story({
	args: {
		state: {
			...ready,
			apps: [{ ...app, connectionCount: 0, connections: [], linkedAccountCount: 1 }],
		},
	},
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Remove" }));
		const dialog = within(await screen.findByRole("alertdialog"));
		await expect(dialog.getByText(/One person must link their account again/u)).toBeVisible();
		await userEvent.click(dialog.getByRole("button", { name: "Remove app" }));
		await expect(args.onSave).toHaveBeenCalledWith({ mode: "remove", id: app.id });
	},
});
export const Disabled = meta.story({
	args: {
		scope: "instance",
		state: { ...ready, apps: [{ ...app, enabled: false, connectionCount: 0, connections: [] }] },
	},
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Enable" }));
		await expect(args.onSave).toHaveBeenCalledWith({
			mode: "update",
			id: app.id,
			body: { version: 2, enabled: true },
		});
	},
});
export const Workspace = meta.story({
	args: { scope: "workspace", state: { ...ready, apps: [] } },
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Register Slack app" }));
		await expect(canvas.getByText(/cannot sign anyone in/u)).toBeVisible();
		await userEvent.type(canvas.getByLabelText("Client ID"), "100.200");
		await userEvent.type(canvas.getByLabelText("App ID"), "A001");
		await userEvent.type(canvas.getByLabelText("Client secret"), "example");
		await userEvent.type(canvas.getByLabelText("Signing secret"), "fixture");
		await userEvent.click(canvas.getByRole("checkbox", { name: "channels:history" }));
		await userEvent.click(canvas.getByRole("button", { name: "Register app" }));
		await expect(args.onSave).toHaveBeenCalledWith({
			mode: "register",
			body: {
				kind: "SLACK",
				clientId: "100.200",
				nativeAppId: "A001",
				clientSecret: "example",
				signingSecret: "fixture",
				serverUrl: "https://slack.com",
				optionalScopes: ["channels:history"],
			},
		});
	},
});
export const ReplaceSecret = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		const heading = canvas.getByRole("heading", { name: "Integration apps" });
		await userEvent.click(canvas.getByRole("button", { name: "Edit" }));
		await waitFor(async () => expect(heading).toHaveFocus());
		await expect(canvas.getByLabelText("New signing secret")).toHaveValue("");
		await userEvent.type(canvas.getByLabelText("New client secret"), "replacement");
		await userEvent.click(canvas.getByRole("button", { name: "Save changes" }));
		await expect(args.onSave).toHaveBeenCalledWith({
			mode: "update",
			id: app.id,
			body: { version: 2, clientSecret: "replacement" },
		});
		await canvas.findByRole("button", { name: "Edit" });
		await waitFor(async () => expect(heading).toHaveFocus());
	},
});
export const MultipleServers = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Register Outline app" }));
		await expect(canvas.queryByLabelText("Signing secret")).toBeNull();
		await expect(canvas.getByRole("combobox", { name: "Server" })).toBeVisible();
	},
});
