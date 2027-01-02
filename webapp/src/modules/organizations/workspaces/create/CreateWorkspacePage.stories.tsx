import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";

import { CreateWorkspacePage } from "./CreateWorkspacePage";

/** The short-name problem, as a reader sees it under the field. */
const shortSlug = "Enter a short name of 3 to 51 characters: a to z, 0 to 9, or hyphens";

/**
 * The first step of creating a workspace: its name and its address. The workspace exists after it,
 * and the next steps connect tools and add people in that workspace.
 */
const meta = preview.meta({
	component: CreateWorkspacePage,
	args: { onCreate: fn(), state: { status: "ready", adminOnly: false } },
	parameters: { layout: "fullscreen" },
	decorators: [withStandardPage],
	tags: ["page"],
});

/** The name makes the short name, and the first step is the current one. */
export const Default = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		await expect(canvas.getByRole("list", { name: "Steps" })).toBeVisible();
		await userEvent.type(canvas.getByRole("textbox", { name: "Display name" }), "Design studio");
		await expect(canvas.getByRole("textbox", { name: "Short name" })).toHaveValue("design-studio");
		await userEvent.click(canvas.getByRole("button", { name: "Create workspace" }));
		await expect(args.onCreate).toHaveBeenCalledWith({
			displayName: "Design studio",
			workspaceSlug: "design-studio",
		});
	},
});

/** The request runs: the button says so and a second submit creates nothing. */
export const Creating = meta.story({
	args: { pending: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: /Creating workspace/u })).toBeVisible();
	},
});

/**
 * Typing inside the short name keeps the caret where the typing is. The field keeps what was typed,
 * and leaving it shows the address the workspace gets: lowercase, with hyphens for spaces.
 */
export const TypingInsideTheShortName = meta.story({
	play: async ({ canvas, userEvent }) => {
		const slug = canvas.getByRole<HTMLInputElement>("textbox", { name: "Short name" });
		await userEvent.type(slug, "my-custom-workspace");
		await userEvent.type(slug, "New ", { initialSelectionStart: 3, initialSelectionEnd: 3 });
		await expect(slug).toHaveValue("my-New custom-workspace");
		await expect(slug.selectionStart).toBe(7);
		await expect(canvas.getByText("my-new-custom-workspace")).toBeVisible();
		await userEvent.tab();
		await expect(slug).toHaveValue("my-new-custom-workspace");
		await expect(slug).toBeValid();
	},
});

/** A short name the reader enters stays quiet until they leave the field, then says what to fix. */
export const ShortNameTooShort = meta.story({
	play: async ({ canvas, userEvent }) => {
		const slug = canvas.getByRole("textbox", { name: "Short name" });
		await userEvent.type(slug, "he");
		await expect(slug).not.toHaveAttribute("aria-invalid");
		await expect(slug).toHaveAccessibleDescription("Workspace address · /w/he");
		await userEvent.tab();
		await expect(slug).toBeInvalid();
		await expect(slug).toHaveAccessibleDescription(`Workspace address · /w/he ${shortSlug}`);
	},
});

/**
 * A name with no letters from a to z makes no short name. "Create workspace" brings the reader to
 * the field that needs an entry, and creates nothing.
 */
export const NoShortNameFromTheName = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.type(canvas.getByRole("textbox", { name: "Display name" }), "Команда");
		await userEvent.click(canvas.getByRole("button", { name: "Create workspace" }));
		const slug = canvas.getByRole("textbox", { name: "Short name" });
		await expect(slug).toHaveFocus();
		await expect(slug).toHaveValue("");
		await expect(slug).toBeInvalid();
		await expect(args.onCreate).not.toHaveBeenCalled();
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });

export const AdminOnly = meta.story({
	args: { state: { status: "ready", adminOnly: true } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Only instance admins can create workspaces")).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Back to app" })).toHaveAttribute("href", "/");
		await expect(canvas.queryByRole("textbox")).not.toBeInTheDocument();
	},
});

const onRetry = fn();

export const LoadFailed = meta.story({
	args: { state: { status: "error", error: { status: 503 }, onRetry, pending: false } },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent(
			"Couldn’t check whether you can create a workspace",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(onRetry).toHaveBeenCalledOnce();
	},
});

export const Retrying = meta.story({
	args: { state: { status: "error", error: { status: 503 }, onRetry, pending: true } },
});

export const OnAPhone = meta.story({
	globals: { viewport: { value: "phone390" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});

export const Dark = meta.story({ globals: { theme: "dark" } });
