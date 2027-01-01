import { createInputController } from "@ui-sdk/core/input";
import { useRef, useState } from "react";
import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import { FEEDBACK_SHORTCUT, useShellShortcut } from "@/app/shell/keyboard-shortcuts";
import { Button } from "@/components/ui/button";
import { expectPendingKeepsFocus, standInRequest } from "@/stories/confirm-by-keyboard";
import { expectDismissed, expectSettledVisible } from "@/stories/overlay";
import { expectNoPageOverflow } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";

import {
	type ProductFeedbackComposerView,
	ProductFeedbackDialog,
	type ProductFeedbackDialogProps,
} from "./ProductFeedbackDialog";

const meta = preview.meta({
	parameters: { docs: isolatedDocs },
	component: ProductFeedbackDialog,
	args: {
		view: "open",
		onViewChange: fn(),
		reportsLink: <a href="/product-feedback">Feedback you sent</a>,
		whoCanHelp: (
			<p className="text-sm">
				Look in the <a href="#guide">user guide</a>, or ask in the{" "}
				<a href="#support">support channel</a>.
			</p>
		),
		pagePath: "/w/$workspaceSlug/practices",
		sharing: { status: "off" },
		pending: false,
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
});

/** Every state of the sharing choice says who can read the report before Send. */
async function expectAdminsNamed() {
	await expect(
		await screen.findByRole("dialog", { name: "Send feedback" }),
	).toHaveAccessibleDescription(
		/The admins of this server read it, with your name and email address\./u,
	);
}

/** The instance does not file reports to GitHub. */
export const Default = meta.story({ play: expectAdminsNamed });

/**
 * Escape sets the panel aside and keeps the draft.
 */
export const EscapeMinimizes = meta.story({
	play: async ({ args, canvas }) => {
		const dialog = within(await screen.findByRole("dialog", { name: "Send feedback" }));
		await userEvent.click(dialog.getByRole("textbox", { name: "Your feedback" }));
		await userEvent.paste("The legend overlaps.");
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

/** Close hides the panel and the corner bar; the button or the shortcut opens the kept draft. */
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
		await userEvent.click(dialog.getByRole("textbox", { name: "Your feedback" }));
		await userEvent.paste("The list jumps when I open it.");
		await expect(dialog.getByRole("button", { name: "Send" })).toHaveAttribute(
			"data-agent-confirm",
			"Sends your report about Hephaestus to the admins of this instance.",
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
		const message = dialog.getByRole("textbox", { name: "Your feedback" });
		await expect(message).toHaveFocus();
		await userEvent.paste("   ");
		await userEvent.click(dialog.getByRole("button", { name: "Send" }));
		await expect(message).toHaveFocus();
		await expect(message).toBeInvalid();
		await userEvent.paste("Missing a link.");
		await expect(message).toBeValid();
		await expect(dialog.queryByText("Write your feedback before sending.")).toBeNull();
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
	args: { pending: true },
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
			"We could not confirm receipt. Your draft is still here. Check “Feedback you sent” before trying again.",
		onSubmit: fn(async () => false),
	},
	play: async () => {
		const dialog = within(await screen.findByRole("dialog"));
		const alert = dialog.getByRole("alert");
		await expect(alert).toHaveTextContent("Check “Feedback you sent” before trying again.");
		await expectSettledVisible(within(alert).getByRole("link", { name: "Feedback you sent" }));
	},
});

export const NoPage = meta.story({ args: { pagePath: undefined } });

/** What a bug says to the admins, the report carries. */
export const Bug = meta.story({
	play: async ({ args }) => {
		const dialog = within(await screen.findByRole("dialog"));
		await userEvent.click(dialog.getByRole("radio", { name: "Bug" }));
		await userEvent.click(dialog.getByRole("textbox", { name: "Your feedback" }));
		await userEvent.paste("The list jumps when I open it.");
		await userEvent.click(dialog.getByRole("button", { name: "Send" }));
		await expect(args.onSubmit).toHaveBeenCalledWith(expect.objectContaining({ kind: "BUG" }));
	},
});

/** A report gets no answer, so a question shows who can give one. What the person wrote stays. */
export const Question = meta.story({
	play: async () => {
		const dialog = within(await screen.findByRole("dialog"));
		await userEvent.click(dialog.getByRole("textbox", { name: "Your feedback" }));
		await userEvent.paste("How do I pin a practice?");
		await userEvent.click(dialog.getByRole("radio", { name: "Question" }));
		await expect(dialog.getByRole("link", { name: "support channel" })).toBeVisible();
		await expect(dialog.queryByRole("button", { name: "Send" })).toBeNull();
		await userEvent.click(dialog.getByRole("radio", { name: "Idea" }));
		await expect(dialog.getByRole("textbox", { name: "Your feedback" })).toHaveValue(
			"How do I pin a practice?",
		);
		await userEvent.click(dialog.getByRole("radio", { name: "Question" }));
	},
});

/** The first report: Send works at once, and nothing is ticked for the person. */
export const FirstReport = meta.story({
	args: { sharing: { status: "public", remembered: false } },
	play: async ({ args }) => {
		await expectAdminsNamed();
		const dialog = within(await screen.findByRole("dialog"));
		await userEvent.click(dialog.getByRole("textbox", { name: "Your feedback" }));
		await userEvent.paste("Let me pin a practice.");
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
export const PrivateRepository = meta.story({
	args: { sharing: { status: "private" } },
	play: expectAdminsNamed,
});
export const SharingLoading = meta.story({
	args: { sharing: { status: "loading" } },
	play: expectAdminsNamed,
});

/** A failed lookup never blocks a report: it stays private, and the toast says so. */
export const SharingError = meta.story({
	args: { sharing: { status: "error" } },
	play: async () => {
		await expectAdminsNamed();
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

/**
 * The panel on a page: a button or its shortcut opens it, and the
 * button gets focus back on Close. A link on the page stands for the screen the report is about. An
 * accepted send closes the panel, as the composer does.
 */
function OnAPage(args: ProductFeedbackDialogProps) {
	const openerRef = useRef<HTMLButtonElement>(null);
	const [view, setView] = useState<ProductFeedbackComposerView>("closed");
	const [message] = useState(createInputController);
	const [pending, setPending] = useState(false);
	const changeView = (next: ProductFeedbackComposerView) => {
		args.onViewChange(next);
		setView(next);
	};
	const openPanel = view === "open" ? message.focus : () => changeView("open");
	useShellShortcut(FEEDBACK_SHORTCUT, openPanel);
	return (
		<>
			<div className="flex items-center gap-4">
				<Button ref={openerRef} variant="outline" onClick={openPanel}>
					Send feedback
				</Button>
				<a href="#practice-profile">Practices</a>
			</div>
			<ProductFeedbackDialog
				{...args}
				view={view}
				onViewChange={changeView}
				returnFocus={openerRef}
				messageController={message}
				pending={pending}
				onSubmit={async (request) => {
					setPending(true);
					const accepted = await args.onSubmit(request);
					setPending(false);
					if (accepted) {
						changeView("closed");
					}
					return accepted;
				}}
			/>
		</>
	);
}

const onAPage = {
	args: {
		view: "closed",
		onSubmit: fn(async () => standInRequest().then(() => true)),
	} satisfies Partial<ProductFeedbackDialogProps>,
	render: (args: ProductFeedbackDialogProps) => <OnAPage {...args} />,
};

const opener = () => screen.getByRole("button", { name: "Send feedback" });
/** A Tab from the text to Send, over the link to the reports that the person sent. */
async function tabToSend(dialog: HTMLElement) {
	await userEvent.tab();
	await expect(within(dialog).getByRole("link")).toHaveFocus();
	await userEvent.tab();
	await expect(within(dialog).getByRole("button", { name: /^Send/u })).toHaveFocus();
}

const openTooltip = () => document.querySelector("[data-slot='tooltip-content'][data-open]");

async function openByKeyboard(): Promise<HTMLElement> {
	await userEvent.tab();
	await expect(opener()).toHaveFocus();
	await userEvent.keyboard("{Enter}");
	const dialog = await screen.findByRole("dialog", { name: "Send feedback" });
	await waitFor(async () =>
		expect(within(dialog).getByRole("textbox", { name: "Your feedback" })).toHaveFocus(),
	);
	return dialog;
}

/**
 * Escape closes the innermost layer first. The tooltip that keyboard focus opens on Close goes on
 * the first press, and the panel stays. The second press closes the empty panel and returns focus to
 * the button.
 */
export const EscapeClosesInnermostFirst = meta.story({
	...onAPage,
	play: async ({ args }) => {
		const dialog = await openByKeyboard();
		await userEvent.tab({ shift: true });
		await userEvent.tab({ shift: true });
		await userEvent.tab({ shift: true });
		await expect(within(dialog).getByRole("button", { name: "Close" })).toHaveFocus();
		await waitFor(async () => expect(openTooltip()).toHaveTextContent("Close"));

		await userEvent.keyboard("{Escape}");
		await waitFor(async () => expect(openTooltip()).toBeNull());
		await expect(within(dialog).getByRole("button", { name: "Close" })).toHaveFocus();
		await expect(args.onViewChange).not.toHaveBeenCalledWith("closed");

		await userEvent.keyboard("{Escape}");
		await expectDismissed();
		await expect(args.onViewChange).toHaveBeenLastCalledWith("closed");
		await waitFor(async () => expect(opener()).toHaveFocus());
	},
});

/** A phone shows the panel over the whole page. Tab from Send stays in the panel. */
export const TabStaysInFullScreenPanel = meta.story({
	...onAPage,
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		const dialog = await openByKeyboard();
		await tabToSend(dialog);
		await userEvent.tab();
		await expect(within(dialog).getByRole("button", { name: "Minimize" })).toHaveFocus();
	},
});

/**
 * On a wide screen, Tab from Send reaches the page. Shift+Tab from Minimize reaches the opener.
 * The panel stays open and the shortcut brings focus back to the text.
 */
export const TabReachesThePage = meta.story({
	...onAPage,
	play: async ({ args }) => {
		const dialog = await openByKeyboard();
		const message = within(dialog).getByRole("textbox", { name: "Your feedback" });
		await tabToSend(dialog);
		await userEvent.tab();
		const page = screen.getByRole("link", { name: "Practices" });
		await expect(page).toHaveFocus();
		await expect(screen.getByRole("dialog", { name: "Send feedback" })).toBeVisible();
		await userEvent.keyboard("{Control>}{Shift>}F{/Shift}{/Control}");
		await expect(message).toHaveFocus();
		await userEvent.type(message, "Keep this draft");
		await tabToSend(dialog);
		await userEvent.tab();
		await expect(page).toHaveFocus();

		await userEvent.tab({ shift: true });
		await expect(opener()).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await waitFor(async () => expect(message).toHaveFocus());
		await expect(message).toHaveValue("Keep this draft");

		await userEvent.tab({ shift: true });
		await userEvent.tab({ shift: true });
		await userEvent.tab({ shift: true });
		await userEvent.tab({ shift: true });
		await expect(within(dialog).getByRole("button", { name: "Minimize" })).toHaveFocus();
		await userEvent.tab({ shift: true });
		await expect(opener()).toHaveFocus();
		await expect(screen.getByRole("dialog", { name: "Send feedback" })).toBeVisible();
		await expect(args.onViewChange).not.toHaveBeenCalledWith("closed");
	},
});

/**
 * The shortcut opens the panel from anywhere on the page. Close sends focus to the button, the
 * one place that always opens the panel again, and not back to where the shortcut was pressed.
 */
export const CloseReturnsToTheButton = meta.story({
	...onAPage,
	play: async () => {
		const page = screen.getByRole("link", { name: "Practices" });
		page.focus();
		await userEvent.keyboard("{Control>}{Shift>}F{/Shift}{/Control}");
		const dialog = await screen.findByRole("dialog", { name: "Send feedback" });
		await waitFor(async () =>
			expect(within(dialog).getByRole("textbox", { name: "Your feedback" })).toHaveFocus(),
		);

		await userEvent.keyboard("{Escape}");
		await expectDismissed();
		await waitFor(async () => expect(opener()).toHaveFocus());
	},
});

/**
 * Escape sets a draft aside: focus goes to the corner button, and Enter there brings the draft back
 * with focus in its text.
 */
export const MinimizeKeepsFocusOnTheDraft = meta.story({
	...onAPage,
	play: async () => {
		await openByKeyboard();
		await userEvent.keyboard("The legend overlaps.");
		await userEvent.keyboard("{Escape}");
		await expectDismissed();
		const draft = screen.getByRole("button", { name: "Feedback draft" });
		await waitFor(async () => expect(draft).toHaveFocus());

		await userEvent.keyboard("{Enter}");
		const dialog = await screen.findByRole("dialog", { name: "Send feedback" });
		const message = within(dialog).getByRole("textbox", { name: "Your feedback" });
		await waitFor(async () => expect(message).toHaveFocus());
		await expect(message).toHaveValue("The legend overlaps.");
	},
});

/**
 * Send stays focused while the report is on its way, so a screen reader does not lose its place.
 * The accepted report closes the panel, and focus returns to the button.
 */
export const SendKeepsFocus = meta.story({
	...onAPage,
	play: async ({ args }) => {
		const dialog = await openByKeyboard();
		await userEvent.keyboard("The legend overlaps.");
		await tabToSend(dialog);
		await userEvent.keyboard("{Enter}");
		await expectPendingKeepsFocus(dialog, "Sending…");

		await expectDismissed();
		await expect(args.onSubmit).toHaveBeenCalledOnce();
		await waitFor(async () => expect(opener()).toHaveFocus());
	},
});
