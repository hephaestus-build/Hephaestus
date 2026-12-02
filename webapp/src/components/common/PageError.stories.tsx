import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";

import { toast } from "@/lib/toast";
import { expectSettledVisible } from "@/stories/overlay";
import { expectNoPageOverflow } from "@/stories/reflow";

import { PageError } from "./PageError";

/**
 * A page that cannot be shown, in place of its content. Retry appears only on a failed load that
 * running the page again can fix: a missing page or a refused one would fail the same way again.
 */
const meta = preview.meta({
	component: PageError,
	parameters: { layout: "fullscreen" },
	tags: ["autodocs"],
	args: { cause: "failed" },
	// The toast queue and clipboard stub can outlive a story.
	beforeEach: () => () => {
		toast.dismiss();
		Reflect.deleteProperty(navigator, "clipboard");
	},
});

export const Default = meta.story({
	args: { onRetry: fn() },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { level: 1, name: "We could not load this page" }),
		).toBeVisible();
		await expect(
			canvas.getByText("Try again. If it keeps failing, contact your instance operator."),
		).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeEnabled();
		await expect(canvas.getByRole("link", { name: "Go to the home page" })).toHaveAttribute(
			"href",
			"/",
		);
	},
});

const REFERENCE = "4bf92f3577b34da6a3ce929d0e0e4736";

/** Answers each of the page's clipboard writes with `written`, and returns the spy that records them. */
function clipboardAnswering(written: () => Promise<void>) {
	const writeText = fn(written);
	Object.defineProperty(navigator, "clipboard", { configurable: true, value: { writeText } });
	return writeText;
}

/**
 * A failed request names its reference, the server's id for it. The reader reads out the first
 * eight characters, or copies the whole reference for the operator.
 */
export const WithReference = meta.story({
	args: { cause: "failed", onRetry: fn(), reference: REFERENCE },
	play: async ({ canvas, userEvent }) => {
		const writeText = clipboardAnswering(async () => undefined);
		await expect(canvas.getByText("4bf92f35")).toBeVisible();

		await userEvent.click(canvas.getByRole("button", { name: "Copy reference" }));

		await expect(writeText).toHaveBeenCalledWith(REFERENCE);
		const messages = within(await screen.findByRole("region", { name: "Notifications" }));
		await expectSettledVisible(messages.getByText("Reference copied"));
	},
});

/** A refused clipboard write tells the reader, who can still read the reference out. */
export const ReferenceNotCopied = meta.story({
	args: { cause: "failed", onRetry: fn(), reference: REFERENCE },
	play: async ({ canvas, userEvent }) => {
		clipboardAnswering(async () => {
			throw new DOMException("Denied", "NotAllowedError");
		});

		await userEvent.click(canvas.getByRole("button", { name: "Copy reference" }));

		const messages = within(await screen.findByRole("region", { name: "Notifications" }));
		await expectSettledVisible(
			messages.getByText("We could not copy that to the clipboard. Try again."),
		);
		await expect(canvas.getByText("4bf92f35")).toBeVisible();
	},
});

/** A failure that a retry cannot fix, such as a refused request, sends the reader on instead. */
export const FailedForGood = meta.story({
	args: { cause: "failed", onRetry: undefined },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { level: 1, name: "We could not load this page" }),
		).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Retry" })).not.toBeInTheDocument();
		await expect(canvas.getByRole("link", { name: "Go to the home page" })).toHaveAttribute(
			"href",
			"/",
		);
	},
});

// The props are a union, so `args.onReload` does not narrow; the story keeps its own spy.
const onReload = fn();

/** The page's code did not load, most often because a newer build replaced it, so a reload can load it. */
export const Outdated = meta.story({
	args: { cause: "outdated", onReload },
	play: async ({ canvas, userEvent }) => {
		await expect(
			canvas.getByRole("heading", { level: 1, name: "This page needs a reload" }),
		).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Retry" })).not.toBeInTheDocument();
		await userEvent.click(canvas.getByRole("button", { name: "Reload" }));
		await expect(onReload).toHaveBeenCalledOnce();
	},
});

export const NotFound = meta.story({
	args: { cause: "not-found" },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { level: 1, name: "We could not find this page" }),
		).toBeVisible();
		// The next step names the action this page offers, not "go back".
		await expect(
			canvas.getByText("It may have been deleted or moved. Go to the home page to continue."),
		).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Retry" })).not.toBeInTheDocument();
		await expect(canvas.getByRole("link", { name: "Go to the home page" })).toHaveAttribute(
			"href",
			"/",
		);
	},
});

export const NoAccess = meta.story({
	args: { cause: "no-access" },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { level: 1, name: "You do not have access to this page" }),
		).toBeVisible();
		await expect(
			canvas.getByText("Ask a workspace admin or instance admin for access."),
		).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Retry" })).not.toBeInTheDocument();
	},
});

export const Dark = meta.story({ args: { onRetry: fn() }, globals: { theme: "dark" } });

/** Retry, the way home and the reference wrap rather than push the page sideways. */
export const OnAPhone = meta.story({
	args: { cause: "failed", onRetry: fn(), reference: REFERENCE },
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: expectNoPageOverflow,
});
