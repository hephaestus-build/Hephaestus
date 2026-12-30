import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";
import { CreateWorkspacePage } from "./CreateWorkspacePage";

/**
 * The first step of creating a workspace. Each provider card is a link named by the provider it
 * shows, so a speech-input user can say what they see. CI runs with GitLab off, so the GitLab card
 * reaches the accessibility check only through these stories.
 */
const meta = preview.meta({
	component: CreateWorkspacePage,
	args: { onCreate: fn(), state: { status: "ready", providers: ["GITHUB", "GITLAB"] } },
	parameters: { layout: "fullscreen" },
	decorators: [withStandardPage],
	tags: ["page"],
});

/** Both providers. Each link is named by the text on its card, the provider first. */
export const GitHubAndGitLab = meta.story({
	play: async ({ canvas }) => {
		const gitlab = canvas.getByRole("link", {
			name: /^Start with GitLab Connect with an access token/u,
		});
		await expect(gitlab).toHaveAttribute("href", "/workspaces/new/gitlab");
		await expect(gitlab).toHaveAccessibleName(
			"Start with GitLab Connect with an access token and select a group to monitor.",
		);
		await expect(
			canvas.getByRole("link", { name: /^Start with GitHub Install the Hephaestus GitHub App/u }),
		).toHaveAttribute("href", "/workspaces/new/github");
	},
});

/** GitLab alone, as on an instance without a GitHub App. */
export const GitLabOnly = meta.story({
	args: { state: { status: "ready", providers: ["GITLAB"] } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("link", { name: /^Start with GitLab Connect with an access token/u }),
		).toBeVisible();
		await expect(
			canvas.queryByRole("link", { name: /^Start with GitHub Install the Hephaestus GitHub App/u }),
		).toBeNull();
	},
});

export const GitHubOnly = meta.story({
	args: { state: { status: "ready", providers: ["GITHUB", "UNKNOWN"] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /^Start with GitHub/u })).toHaveAttribute(
			"href",
			"/workspaces/new/github",
		);
		await expect(canvas.getAllByRole("link", { name: /^Start with/u })).toHaveLength(1);
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });

export const NoProviders = meta.story({
	args: { state: { status: "ready", providers: [] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Start without code")).toBeVisible();
	},
});

export const AdminOnly = meta.story({
	args: { state: { status: "ready", adminOnly: true } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Workspace creation is admin-only")).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Back to app" })).toHaveAttribute("href", "/");
		await expect(canvas.getAllByRole("link")).toHaveLength(1);
	},
});

const onRetry = fn();

export const LoadFailed = meta.story({
	args: { state: { status: "error", error: { status: 503 }, onRetry, pending: false } },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent(
			"We could not load the provider options",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(onRetry).toHaveBeenCalledOnce();
	},
});

export const Retrying = meta.story({
	args: { state: { status: "error", error: { status: 503 }, onRetry, pending: true } },
});

export const OnAPhone = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});

export const Dark = meta.story({ globals: { theme: "dark" } });

export const WithoutCode = meta.story({
	args: { state: { status: "ready", providers: [] } },
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: /^Start without code/u }));
		await userEvent.type(canvas.getByRole("textbox", { name: /Display name/u }), "Design studio");
		await expect(canvas.getByRole("textbox", { name: /Short name/u })).toHaveValue("design-studio");
		await userEvent.click(canvas.getByRole("button", { name: "Create workspace" }));
		await expect(args.onCreate).toHaveBeenCalledWith({
			displayName: "Design studio",
			workspaceSlug: "design-studio",
		});
	},
});
