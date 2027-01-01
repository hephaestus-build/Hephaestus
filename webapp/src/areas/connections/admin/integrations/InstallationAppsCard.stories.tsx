import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";
import type { InstallationApp } from "@/api/types.gen";
import { InstallationAppsCard } from "./InstallationAppsCard";

const app = {
	id: "d20864ad-586b-421c-bd85-b80a24cd0727",
	kind: "SLACK",
	clientId: "128.410",
	serverUrl: "https://slack.com",
	enabled: true,
	allowed: false,
} satisfies InstallationApp;
const meta = preview.meta({
	component: InstallationAppsCard,
	args: {
		state: { status: "ready", apps: [app] },
		pending: false,
		onChoose: fn(),
	},
	parameters: { layout: "padded" },
});
export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const Failed = meta.story({
	args: {
		state: { status: "error", error: new Error("Unavailable"), onRetry: fn(), pending: false },
	},
});
export const NoApps = meta.story({ args: { state: { status: "ready", apps: [] } } });
export const Allow = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Allow app" }));
		await expect(args.onChoose).toHaveBeenCalledWith(app.id, true);
	},
});
export const Pending = meta.story({ args: { pending: true } });
export const Refused = meta.story({
	args: { error: "The app changed. Reload the page and try again." },
});
export const Disabled = meta.story({
	args: { state: { status: "ready", apps: [{ ...app, enabled: false, allowed: true }] } },
});
export const Withdraw = meta.story({
	args: { state: { status: "ready", apps: [{ ...app, allowed: true }] } },
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Withdraw access" }));
		const dialog = within(await screen.findByRole("alertdialog"));
		await expect(dialog.getByText(/Sign-ins and connections/u)).toBeVisible();
		await userEvent.click(dialog.getByRole("button", { name: "Withdraw access" }));
		await expect(args.onChoose).toHaveBeenCalledWith(app.id, false);
	},
});
