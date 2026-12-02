import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview from "#.storybook/preview";

import { expectSettledVisible } from "@/stories/overlay";
import { expectNoPageOverflow } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";

import { ProductFeedbackDialog } from "./ProductFeedbackDialog";

const meta = preview.meta({
	component: ProductFeedbackDialog,
	args: {
		view: "open",
		onViewChange: fn(),
		reportsLink: <a href="/product-feedback">Your reports</a>,
		pagePath: "/w/$workspaceSlug/practice-profile",
		sharing: { status: "off" },
		isSubmitting: false,
		onSubmit: fn(async () => true),
	},
	render: (args) => (
		<Stateful initial={args.view}>
			{(view, setView) => (
				<ProductFeedbackDialog
					{...args}
					view={view}
					onViewChange={(next) => {
						args.onViewChange(next);
						setView(next);
					}}
				/>
			)}
		</Stateful>
	),
	tags: ["autodocs"],
});

export const Default = meta.story();

/**
 * The panel is not modal: the page behind it keeps working and is not blurred, so the person can
 * look at what they report on. Escape tucks the panel into the corner; the draft stays.
 */
export const EscapeMinimizes = meta.story({
	play: async ({ args, canvas }) => {
		const dialog = within(await screen.findByRole("dialog", { name: "Send feedback" }));
		await userEvent.type(
			dialog.getByRole("textbox", { name: "Your feedback" }),
			"The legend overlaps.",
		);
		await userEvent.keyboard("{Escape}");
		await expect(args.onViewChange).toHaveBeenLastCalledWith("minimized");
		await userEvent.click(await canvas.findByRole("button", { name: "Feedback draft" }));
		await expectSettledVisible(await screen.findByRole("textbox", { name: "Your feedback" }));
		await expect(screen.getByRole("textbox", { name: "Your feedback" })).toHaveValue(
			"The legend overlaps.",
		);
	},
});

export const Minimized = meta.story({
	args: { view: "minimized" },
	play: async ({ args, canvas }) => {
		await expect(screen.queryByRole("dialog")).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Feedback draft" }));
		await expect(args.onViewChange).toHaveBeenLastCalledWith("open");
	},
});

/** Close hides the panel and the corner bar; the header button or the shortcut opens the kept draft. */
export const Closes = meta.story({
	play: async ({ args }) => {
		const dialog = within(await screen.findByRole("dialog", { name: "Send feedback" }));
		await userEvent.click(dialog.getByRole("button", { name: "Close" }));
		await expect(args.onViewChange).toHaveBeenLastCalledWith("closed");
	},
});

export const SendsFeedbackWithoutContext = meta.story({
	play: async () => {
		const dialog = within(await screen.findByRole("dialog"));
		await userEvent.type(
			dialog.getByRole("textbox", { name: "Your feedback" }),
			"The list jumps when I open it.",
		);
		await userEvent.click(dialog.getByRole("button", { name: "Send" }));
		await expect(dialog.getByRole("textbox", { name: "Your feedback" })).toHaveValue("");
	},
});

export const EmptySubmission = meta.story({
	play: async () => {
		const dialog = within(await screen.findByRole("dialog"));
		await userEvent.click(dialog.getByRole("button", { name: "Send" }));
		await expect(dialog.getByText("Write your feedback before sending.")).toBeVisible();
		await expect(dialog.getByRole("textbox", { name: "Your feedback" })).toHaveFocus();
	},
});

export const NearTheLimit = meta.story({
	play: async () => {
		const dialog = within(await screen.findByRole("dialog"));
		const field = dialog.getByRole("textbox", { name: "Your feedback" });
		await expect(dialog.queryByText(/characters left$/u)).toBeNull();
		await userEvent.click(field);
		await userEvent.paste("x".repeat(4600));
		await expectSettledVisible(dialog.getByText("400 characters left"));
	},
});

export const Sending = meta.story({
	args: { isSubmitting: true },
	play: async () => {
		const dialog = within(await screen.findByRole("dialog"));
		await expect(dialog.getByRole("button", { name: "Sending…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(dialog.getByRole("textbox", { name: "Your feedback" })).toBeDisabled();
	},
});

export const Error = meta.story({
	args: {
		error:
			"We could not confirm receipt. Your draft is still here. Check Your reports before trying again.",
		onSubmit: fn(async () => false),
	},
	play: async () => {
		const dialog = within(await screen.findByRole("dialog"));
		await expect(dialog.getByRole("alert")).toBeVisible();
		await expect(dialog.getByRole("link", { name: "Your reports" })).toBeVisible();
	},
});

export const NoPage = meta.story({ args: { pagePath: undefined } });

/** The first report: Send works at once, and nothing is ticked for the person. */
export const FirstReport = meta.story({
	args: { sharing: { status: "public", remembered: false } },
	play: async ({ args }) => {
		const dialog = within(await screen.findByRole("dialog"));
		await userEvent.type(
			dialog.getByRole("textbox", { name: "Your feedback" }),
			"Let me pin a practice.",
		);
		await expect(
			dialog.getByRole("checkbox", { name: "Post as a public GitHub issue" }),
		).not.toBeChecked();
		await userEvent.click(dialog.getByRole("button", { name: "Send" }));
		await expect(args.onSubmit).toHaveBeenCalledWith(expect.objectContaining({ share: false }));
	},
});

export const RememberedPublic = meta.story({
	args: { sharing: { status: "public", remembered: true } },
	play: async () => {
		const dialog = within(await screen.findByRole("dialog"));
		await expect(
			dialog.getByRole("checkbox", { name: "Post as a public GitHub issue" }),
		).toBeChecked();
	},
});
export const PrivateRepository = meta.story({ args: { sharing: { status: "private" } } });
export const SharingLoading = meta.story({ args: { sharing: { status: "loading" } } });

/** A failed lookup never blocks a report: it stays private, and the toast says so. */
export const SharingError = meta.story({
	args: { sharing: { status: "error" } },
	play: async () => {
		const dialog = within(await screen.findByRole("dialog"));
		await expect(dialog.getByRole("button", { name: "Send" })).toBeEnabled();
		await expect(dialog.queryByRole("checkbox")).toBeNull();
	},
});

export const Narrow = meta.story({
	args: { sharing: { status: "public", remembered: false } },
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await screen.findByRole("checkbox", { name: "Post as a public GitHub issue" });
		await expectNoPageOverflow();
	},
});
