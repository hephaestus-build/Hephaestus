import { expect, screen, waitFor, within } from "storybook/test";
import preview, { modalDocs } from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import { Dialog, DialogContent, DialogHeader, DialogTitle } from "@/components/ui/dialog";
import { ToastHost } from "@/components/ui/ToastHost";
import { toast } from "@/lib/toast";
import { expectSettledVisible } from "@/stories/overlay";
import {
	expectControlOnScreen,
	expectNoOverflowingElement,
	expectWithinViewport,
} from "@/stories/reflow";
import { deferred } from "@/test/async";

const meta = preview.meta({
	component: ToastHost,
	parameters: { docs: modalDocs, layout: "centered" },
	tags: ["autodocs"],
});

async function notifications() {
	return within(await screen.findByRole("region", { name: "Notifications" }));
}

const failure = "We could not save the budget. Try again.";

/** An error reaches the alert region and stays available until dismissed. */
export const Failure = meta.story({
	render: () => (
		<Button
			onClick={() => {
				toast.error(failure);
			}}
		>
			Save
		</Button>
	),
	play: async ({ canvas, userEvent }) => {
		const announcer = screen.getByRole("alert");
		await expect(announcer).toBeEmptyDOMElement();
		await expect(screen.queryByRole("list")).toBeNull();

		await userEvent.click(canvas.getByRole("button", { name: "Save" }));
		const messages = await notifications();
		const list = within(messages.getByRole("list"));
		await expect(list.getAllByRole("listitem")).toHaveLength(1);
		await expectSettledVisible(list.getByRole("listitem", { name: failure }));
		await waitFor(async () => expect(announcer).toHaveTextContent(failure));
		await expect(screen.getByRole("alert")).toBe(announcer);

		await userEvent.click(messages.getByRole("button", { name: "Close message" }));
		await waitFor(async () => expect(messages.queryByRole("list")).toBeNull());
	},
});

/** A warning names how many changes failed. */
export const PartialFailure = meta.story({
	render: () => (
		<Button
			onClick={() => {
				toast.warning("Changed 2 of 3. 1 could not be changed.");
			}}
		>
			Change practices
		</Button>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Change practices" }));
		const messages = await notifications();
		await expectSettledVisible(messages.getByText("Changed 2 of 3. 1 could not be changed."));
	},
});

const hidden = "Ada Lovelace is hidden from activity";
const shown = "Ada Lovelace is shown again";

function HideButton({ restore }: { restore?: () => Promise<void> }) {
	function hide() {
		toast.success(hidden, {
			duration: Number.POSITIVE_INFINITY,
			action: {
				label: "Undo",
				onAction: async () => {
					await restore?.();
					toast.success(shown);
				},
			},
		});
	}

	return <Button onClick={hide}>Hide from activity</Button>;
}

/** Undo replaces the original outcome with a confirmation. */
export const WithUndo = meta.story({
	render: () => <HideButton />,
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Hide from activity" }));
		const messages = await notifications();
		await userEvent.click(messages.getByRole("button", { name: "Undo" }));
		await messages.findByText(shown);
	},
});

/** The Undo button remains reachable over a modal dialog. */
export const UndoOverAnOpenDialog = meta.story({
	render: () => (
		<Dialog defaultOpen>
			<DialogContent>
				<DialogHeader>
					<DialogTitle>Activity</DialogTitle>
				</DialogHeader>
				<HideButton />
			</DialogContent>
		</Dialog>
	),
	play: async ({ userEvent }) => {
		const dialog = await screen.findByRole("dialog", { name: "Activity" });
		await userEvent.click(await screen.findByRole("button", { name: "Hide from activity" }));
		const messages = await notifications();
		const undo = messages.getByRole("button", { name: "Undo" });
		await expectSettledVisible(undo);
		const box = undo.getBoundingClientRect();
		const target = document.elementFromPoint(box.x + box.width / 2, box.y + box.height / 2);
		await expect(undo.contains(target)).toBe(true);
		await userEvent.click(undo);
		await messages.findByText(shown);
		await expect(dialog).toBeVisible();
	},
});

/** Escape on a persistent message leaves the dialog underneath it open. */
export const EscapeFromAPersistentMessage = meta.story({
	tags: ["!dev", "!autodocs"],
	render: () => (
		<Dialog defaultOpen>
			<DialogContent>
				<DialogHeader>
					<DialogTitle>Activity</DialogTitle>
				</DialogHeader>
				<Button
					onClick={() => {
						toast.error("We could not open Ask Hephaestus.", { dismissible: false });
					}}
				>
					Ask Hephaestus
				</Button>
			</DialogContent>
		</Dialog>
	),
	play: async ({ userEvent }) => {
		const dialog = await screen.findByRole("dialog", { name: "Activity" });
		await userEvent.click(within(dialog).getByRole("button", { name: "Ask Hephaestus" }));
		const messages = await notifications();
		const message = messages.getByRole("listitem", { name: "We could not open Ask Hephaestus." });
		await userEvent.keyboard("{Alt>}t{/Alt}");
		await expect(message).toHaveFocus();
		await userEvent.keyboard("{Escape}");
		await expect(message).toHaveFocus();
		await expect(dialog).toBeVisible();
	},
});

export const UndoShowsItsFocus = meta.story({
	tags: ["!dev", "!autodocs"],
	render: WithUndo.input.render,
	play: async ({ canvas, userEvent }) => {
		canvas.getByRole("button", { name: "Hide from activity" }).focus();
		await userEvent.keyboard("{Enter}");
		const messages = await notifications();
		await userEvent.keyboard("{Alt>}t{/Alt}");

		// The toast itself, focused by the keyboard, wears the shared ring.
		const message = messages.getByRole("listitem", { name: hidden });
		await expect(message).toHaveFocus();
		await expect(message.matches(":focus-visible")).toBe(true);
		await expect(getComputedStyle(message).outlineStyle).toBe("solid");

		await userEvent.tab();
		const undo = messages.getByRole("button", { name: "Undo" });
		await expect(undo).toHaveFocus();
		await expect(undo.matches(":focus-visible")).toBe(true);
		// One ring: the Button's border and shadow ring, with no outline on top of it.
		const { outlineStyle, boxShadow } = getComputedStyle(undo);
		await expect(outlineStyle).toBe("none");
		await expect(boxShadow).not.toBe("none");
	},
});

export const UndoShowsItsFocusInDarkMode = meta.story({
	...UndoShowsItsFocus.input,
	tags: ["!dev", "!autodocs"],
	globals: { theme: "dark" },
});

/** While Undo runs, the action announces the pending state. */
export const UndoPending = meta.story({
	render: () => {
		const response = deferred();
		return (
			<div className="flex gap-2">
				<HideButton restore={async () => response.promise} />
				<Button onClick={() => response.resolve()}>Finish restoring</Button>
			</div>
		);
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Hide from activity" }));
		const messages = await notifications();
		await userEvent.click(messages.getByRole("button", { name: "Undo" }));
		const working = messages.getByRole("button", { name: "Undoing…" });
		await expect(working).toHaveAttribute("aria-busy", "true");
		await expect(working.querySelector("[data-slot=spinner]")).toBeNull();
		await waitFor(async () => expect(working.querySelector("[data-slot=spinner]")).not.toBeNull(), {
			timeout: 2000,
		});
		await waitFor(async () => expect(screen.getByRole("status")).toHaveTextContent("Undoing…"));
		messages.getByText(hidden);
		await userEvent.click(canvas.getByRole("button", { name: "Finish restoring" }));
		await messages.findByText(shown);
		await waitFor(async () => expect(messages.queryByText(hidden)).toBeNull());
	},
});

/** A failed Undo updates the same message. Retry runs the action again. */
export const RetryUndo = meta.story({
	render: () => (
		<Button
			onClick={() => {
				let retry = false;
				const id = toast.success(hidden, {
					duration: Number.POSITIVE_INFINITY,
					action: {
						label: "Undo",
						onAction: async () => {
							if (!retry) {
								retry = true;
								toast.update(id, {
									type: "error",
									title: "We could not restore activity",
									description: "Check your connection and try again.",
								});
								throw new Error("Offline");
							}
							toast.success(shown);
						},
					},
				});
			}}
		>
			Hide from activity
		</Button>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Hide from activity" }));
		const messages = await notifications();
		const original = messages.getByRole("listitem", { name: hidden });
		await userEvent.click(messages.getByRole("button", { name: "Undo" }));
		const retry = await messages.findByRole("button", { name: "Retry" });
		await expect(original).toHaveTextContent("We could not restore activity");
		await expect(messages.getAllByRole("listitem")).toHaveLength(1);
		await userEvent.click(retry);
		await messages.findByText(shown);
		await waitFor(async () => expect(original).not.toBeInTheDocument());
	},
});

/** A successful change appears in the notification stack. */
export const Success = meta.story({
	render: () => (
		<Button
			onClick={() => {
				toast.success("Budget saved");
			}}
		>
			Save
		</Button>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Save" }));
		const messages = await notifications();
		const title = messages.getByText("Budget saved");
		await expectSettledVisible(title);
		const textBox = title.getBoundingClientRect();
		const closeBox = messages
			.getByRole("button", { name: "Close message" })
			.getBoundingClientRect();
		await expect(closeBox.height).toBeGreaterThanOrEqual(32);
		await expect(textBox.y + textBox.height / 2).toBeCloseTo(closeBox.y + closeBox.height / 2);
	},
});

/** The keyboard shortcut moves focus into the stack. Escape returns it to the page. */
export const KeyboardDismiss = meta.story({
	tags: ["!dev", "!autodocs"],
	render: () => (
		<Button
			onClick={() => {
				toast.error("We could not save the budget");
				toast.error("We could not save the cap");
			}}
		>
			Save
		</Button>
	),
	play: async ({ canvas, userEvent }) => {
		const save = canvas.getByRole("button", { name: "Save" });
		save.focus();
		await userEvent.keyboard("{Enter}");
		const messages = await notifications();

		await userEvent.keyboard("{Alt>}t{/Alt}");
		const newest = messages.getByRole("listitem", { name: "We could not save the cap" });
		await expect(newest).toHaveFocus();
		await expect(getComputedStyle(newest).transitionProperty).toBe("none");
		await userEvent.keyboard("{Escape}");
		await expect(
			messages.getByRole("listitem", { name: "We could not save the budget" }),
		).toHaveFocus();
		await waitFor(async () => expect(messages.getAllByRole("listitem")).toHaveLength(1));

		await userEvent.tab();
		await expect(messages.getByRole("button", { name: "Close message" })).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await waitFor(async () => expect(save).toHaveFocus());
		await waitFor(async () => expect(messages.queryAllByRole("listitem")).toHaveLength(0));
	},
});

const longName = "Ana María de los Ángeles Fernández de Córdoba";
const longError = `We could not show ${longName} in activity again`;

/** Long messages wrap without pushing the controls off the screen. */
export const LongMessageAt320px = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	render: () => (
		<Button
			onClick={() => {
				toast.error(longError, {
					description:
						"Your workspace could not save this change. Check your connection and try again. If it keeps failing, ask a workspace admin for help.",
					action: { label: "Retry", onAction: () => toast.success("Activity updated") },
				});
			}}
		>
			Restore visibility
		</Button>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Restore visibility" }));
		const messages = await notifications();
		const message = messages.getByRole("listitem", { name: longError });
		await expectSettledVisible(message);
		await expectWithinViewport(message);
		await expectNoOverflowingElement(message);
		await expectControlOnScreen(messages.getByRole("button", { name: "Retry" }));
		await expectControlOnScreen(messages.getByRole("button", { name: "Close message" }));
	},
});

/** Three visible messages keep separate targets. */
export const ThreeMessages = meta.story({
	render: () => (
		<Button
			onClick={() => {
				toast.error("We could not save the budget");
				toast.warning("One practice could not be changed");
				toast.success("Connection settings saved");
			}}
		>
			Show messages
		</Button>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Show messages" }));
		const messages = await notifications();
		const newest = messages.getByRole("listitem", { name: "Connection settings saved" });
		const middle = messages.getByRole("listitem", { name: "One practice could not be changed" });
		const oldest = messages.getByRole("listitem", { name: "We could not save the budget" });
		await expectSettledVisible(newest);
		await expectSettledVisible(middle);
		await expectSettledVisible(oldest);
		await expect(newest.getBoundingClientRect().top).toBeGreaterThan(
			middle.getBoundingClientRect().bottom,
		);
		await expect(middle.getBoundingClientRect().top).toBeGreaterThan(
			oldest.getBoundingClientRect().bottom,
		);
		await userEvent.click(within(middle).getByRole("button", { name: "Close message" }));
		await waitFor(async () => expect(messages.getAllByRole("listitem")).toHaveLength(2));
		await expect(newest.getBoundingClientRect().top).toBeGreaterThan(
			oldest.getBoundingClientRect().bottom,
		);
	},
});

/** Dismissing one message with a pointer leaves the remaining timers running. */
export const MouseDismissLetsOtherMessagesExpire = meta.story({
	tags: ["!dev", "!autodocs"],
	render: () => (
		<Button
			onClick={() => {
				toast.success("Budget saved", { duration: 1500 });
				toast.warning("One practice could not be changed");
			}}
		>
			Show messages
		</Button>
	),
	play: async ({ canvas, userEvent }) => {
		// Load the native pointer driver before the first message starts its timer.
		const browser = Reflect.has(globalThis, "__vitest_browser__")
			? await import("vite-plus/test/browser/context")
			: undefined;
		const show = canvas.getByRole("button", { name: "Show messages" });
		await userEvent.click(show);
		const region = await screen.findByRole("region", { name: "Notifications" });
		const messages = within(region);
		const closing = messages.getByRole("listitem", { name: "One practice could not be changed" });
		const close = within(closing).getByRole("button", { name: "Close message" });
		await expectSettledVisible(close);

		const saved = messages.getByRole("listitem", { name: "Budget saved" });
		if (browser) {
			await browser.userEvent.hover(close);
			await expect(saved).toHaveAttribute("data-paused");
			await browser.userEvent.click(close);
			await browser.page.getByRole("button", { name: "Show messages" }).hover();
		} else {
			// user-event never leaves the region once the button under its pointer is gone, since
			// the region takes no pointer events, so its hover would hold the timers. Without the
			// test browser there is no real pointer to model: press the button directly.
			close.click();
		}

		await expect(region.contains(document.activeElement)).toBe(false);
		await expect(show).toHaveFocus();
		await waitFor(async () => expect(saved).not.toBeInTheDocument(), {
			timeout: 3000,
		});
	},
});
