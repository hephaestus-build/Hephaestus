import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { SignInPanel } from "~/components/options/SignInPanel";

const OPTIONS = {
	options: [
		{ registrationId: "github", displayName: "GitHub", providerType: "GITHUB" },
		{ registrationId: "gitlab-lrz", displayName: "LRZ GitLab", providerType: "GITLAB" },
		{ registrationId: "figma", displayName: "Figma", providerType: "FIGMA" },
		{ registrationId: "university", displayName: "University", providerType: "OIDC" },
	],
	devSignIn: false,
	registered: true,
	extensionId: "ijkajblcbajjpjbknfgdiiiljipafiko",
};

const meta = preview.meta({
	component: SignInPanel,
	tags: ["autodocs"],
	args: {
		instanceHost: "hephaestus.example.test",
		options: { status: "ready", options: OPTIONS },
		attempt: { status: "idle" },
		onSignIn: fn(),
		onDevSignIn: fn(),
	},
});

export const Default = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(
			canvas.getByRole("button", { name: "Sign in with \u2068LRZ GitLab\u2069" }),
		);
		await expect(args.onSignIn).toHaveBeenCalledWith("gitlab-lrz");
		await expect(
			canvas.getByText(/until you close Chrome or 7 days pass, whichever comes first/u),
		).toBeVisible();
	},
});

export const DevelopmentSignIn = meta.story({
	args: { options: { status: "ready", options: { ...OPTIONS, options: [], devSignIn: true } } },
	play: async ({ canvas, userEvent, args }) => {
		const name = canvas.getByLabelText("User name");
		const sample = document.createElement("span");
		sample.style.color = "var(--control-edge)";
		name.after(sample);
		const edge = getComputedStyle(sample).color;
		sample.remove();
		await expect(getComputedStyle(name).borderTopColor).toBe(edge);
		await userEvent.type(name, "e2e");
		await userEvent.click(canvas.getByRole("checkbox", { name: "Instance admin" }));
		await userEvent.click(canvas.getByRole("button", { name: "Sign in as developer" }));
		await expect(args.onDevSignIn).toHaveBeenCalledWith("e2e", true);
	},
});

export const Pending = meta.story({
	args: { attempt: { status: "pending", registrationId: "github" } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("button", { name: "Sign in with \u2068GitHub\u2069" }),
		).toBeDisabled();
		await expect(
			canvas.getByRole("button", { name: "Sign in with \u2068LRZ GitLab\u2069" }),
		).toBeDisabled();
	},
});

/** Closing the sign-in window is not an error: nothing changed, and every way in is offered again. */
export const Cancelled = meta.story({
	args: { attempt: { status: "cancelled" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent(/canceled and nothing changed/u);
		await expect(canvas.queryByRole("alert")).toBeNull();
		await expect(
			canvas.getByRole("button", { name: "Sign in with \u2068GitHub\u2069" }),
		).toBeEnabled();
	},
});

export const SignInFailed = meta.story({
	args: {
		attempt: { status: "failed", message: "We could not finish signing you in. Try again." },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent(/could not finish signing you in/u);
		await expect(
			canvas.getByRole("button", { name: "Sign in with \u2068GitHub\u2069" }),
		).toBeEnabled();
	},
});

export const NotRegistered = meta.story({
	args: { options: { status: "ready", options: { ...OPTIONS, registered: false } } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("ijkajblcbajjpjbknfgdiiiljipafiko")).toBeVisible();
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

export const Loading = meta.story({ args: { options: { status: "loading" } } });

export const Failed = meta.story({
	args: {
		options: { status: "error", message: "We could not reach Hephaestus.", onRetry: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeEnabled();
	},
});
