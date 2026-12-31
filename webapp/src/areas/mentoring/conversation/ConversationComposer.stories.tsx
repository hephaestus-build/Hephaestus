import type { Decorator, StoryContext } from "@storybook/react-vite";
import { createInputController } from "@ui-sdk/core/input";
import { useState } from "react";
import { expect, fn, screen, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { RemovableToken } from "@/components/patterns/results/RemovableToken";
import { Button } from "@/components/ui/button";
import { pageBridge } from "@/lib/page-tools/bridge";
import { toolsOnPage } from "@/lib/page-tools/tools-on-page";
import { expectSettledVisible } from "@/stories/overlay";

import { ConversationComposer, type ConversationComposerProps } from "./ConversationComposer";

const meta = preview.meta({
	component: ConversationComposer,
	parameters: { layout: "padded" },
	args: { label: "Message Hephaestus", placeholder: "Message Hephaestus", onSend: fn() },
	decorators: [
		(Story) => (
			<div className="max-w-3xl">
				<Story />
			</div>
		),
	],
});

/** The height of one line of text in `field`, with the field's own padding. */
function oneLineHeight(field: HTMLElement): number {
	const style = getComputedStyle(field);
	return (
		Number.parseFloat(style.lineHeight) +
		Number.parseFloat(style.paddingTop) +
		Number.parseFloat(style.paddingBottom)
	);
}

/**
 * Enter sends; Shift+Enter starts a new line; an empty message does not send. Empty, the field is
 * one line tall; it grows with each line written, and is one line again once the message is sent.
 * After a click on Send, focus is back in the field for the next message. On a touch screen, whose
 * keyboard has no Shift, Return starts a new line and Send sends.
 */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const field = canvas.getByRole("textbox", { name: "Message Hephaestus" });
		const empty = field.getBoundingClientRect().height;
		await expect(empty).toBeLessThanOrEqual(oneLineHeight(field) + 1);
		await expect(canvas.getByRole("button", { name: "Send message" })).toBeDisabled();
		await userEvent.type(field, "First line{Shift>}{Enter}{/Shift}second line");
		await expect(field.getBoundingClientRect().height).toBeGreaterThan(empty);
		await expect(args.onSend).not.toHaveBeenCalled();
		await userEvent.keyboard("{Enter}");
		await expect(args.onSend).toHaveBeenCalledWith("First line\nsecond line");
		await expect(field).toHaveValue("");
		await expect(field.getBoundingClientRect().height).toBe(empty);
		await userEvent.type(field, "Clicked");
		await userEvent.click(canvas.getByRole("button", { name: "Send message" }));
		await expect(args.onSend).toHaveBeenLastCalledWith("Clicked");
		await expect(field).toHaveFocus();
	},
});

function ComposerWithReply(args: ConversationComposerProps) {
	const [reply] = useState(createInputController);
	return (
		<div className="flex flex-col items-start gap-4">
			<Button variant="link" onClick={reply.focus}>
				Reply
			</Button>
			<ConversationComposer {...args} controller={reply} />
		</div>
	);
}

/** Reply on the thread starter brings the reader back to the same draft. */
export const ReturnToReply = meta.story({
	args: { label: "Reply in thread", placeholder: "Reply in thread" },
	render: (args) => <ComposerWithReply {...args} />,
	play: async ({ canvas, userEvent }) => {
		const field = canvas.getByRole("textbox", { name: "Reply in thread" });
		await userEvent.type(field, "Which change?");
		await userEvent.click(canvas.getByRole("button", { name: "Reply" }));
		await expect(field).toHaveFocus();
		await expect(field).toHaveValue("Which change?");
	},
});

/**
 * Hephaestus is answering. Send stays: a message written now waits as a follow-up. Stop sits beside it
 * rather than replacing it, so stopping and asking are never the same press. It is the one Stop
 * while Hephaestus answers, and an icon, so a pointer that rests on it reads its name.
 */
export const Busy = meta.story({
	args: { stop: { label: "Stop answer", onStop: fn() } },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.type(
			canvas.getByRole("textbox", { name: "Message Hephaestus" }),
			"And one more{Enter}",
		);
		await expect(args.onSend).toHaveBeenCalledWith("And one more");
		const stop = canvas.getByRole("button", { name: "Stop answer" });
		await userEvent.hover(stop);
		await expectSettledVisible(
			await screen.findByText("Stop answer", { selector: "[data-slot=tooltip-content]" }),
		);
		await userEvent.click(stop);
		await expect(args.stop?.onStop).toHaveBeenCalledOnce();
	},
});

/** A send that moves focus to Stop keeps it there: the field does not take it back. */
export const FocusStaysOnStop = meta.story({
	args: {
		stop: { label: "Stop answer", onStop: fn() },
		onSend: fn(() => screen.getByRole("button", { name: "Stop answer" }).focus()),
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.type(canvas.getByRole("textbox"), "What can I try?");
		await userEvent.click(canvas.getByRole("button", { name: "Send message" }));
		await expect(canvas.getByRole("button", { name: "Stop answer" })).toHaveFocus();
	},
});

function StoppableComposer(props: ConversationComposerProps) {
	const [answering, setAnswering] = useState(true);
	return (
		<ConversationComposer
			{...props}
			stop={answering ? { label: "Stop answer", onStop: () => setAnswering(false) } : undefined}
		/>
	);
}

/** Stop leaves when the answer ends, and the field takes its focus. */
export const FocusLeavesStop = meta.story({
	render: (args) => <StoppableComposer {...args} />,
	play: async ({ canvas, userEvent }) => {
		canvas.getByRole("button", { name: "Stop answer" }).focus();
		await userEvent.keyboard("{Enter}");
		await waitFor(async () => expect(canvas.getByRole("textbox")).toHaveFocus());
	},
});

const REMOVE_WORK = "Do not ask about this work";

function askedAbout(label: string) {
	return <RemovableToken label={label} removeLabel={REMOVE_WORK} onRemove={fn()} />;
}

/** In the Hephaestus panel: the open work travels with the question until the developer removes it. */
export const WithContext = meta.story({
	args: { context: askedAbout("About Pull request #482") },
});

/** The composer as the Hephaestus panel draws it in a 319px phone window: 287px inside the panel's padding. */
function PhonePanel(Story: Parameters<Decorator>[0]) {
	return (
		<div className="w-[287px]">
			<Story />
		</div>
	);
}

function overlaps(a: DOMRect, b: DOMRect): boolean {
	return a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom;
}

/**
 * Removing the work, Stop and Send each keep a target of at least 24 by 24 pixels (WCAG 2.5.8),
 * inside the composer and clear of each other, and the work's name ends before its remove control.
 */
function keepsControlsApart(work: string) {
	return async ({ canvas }: StoryContext<ConversationComposerProps>) => {
		const frame = canvas
			.getByRole("textbox", { name: "Message Hephaestus" })
			.parentElement?.getBoundingClientRect();
		if (frame === undefined) {
			throw new Error("Expected the field inside the composer's frame");
		}
		const [remove, ...rest] = [REMOVE_WORK, "Stop answer", "Send message"].map((name) =>
			canvas.getByRole("button", { name }).getBoundingClientRect(),
		);
		if (remove === undefined) {
			throw new Error("Expected the work's remove control");
		}
		const controls = [remove, ...rest];
		for (const [index, control] of controls.entries()) {
			await expect(Math.min(control.width, control.height)).toBeGreaterThanOrEqual(24);
			await expect(control.left).toBeGreaterThanOrEqual(frame.left);
			await expect(control.right).toBeLessThanOrEqual(frame.right);
			for (const other of controls.slice(index + 1)) {
				await expect(overlaps(control, other)).toBe(false);
			}
		}
		await expect(canvas.getByText(work).getBoundingClientRect().right).toBeLessThanOrEqual(
			remove.left,
		);
	};
}

const BUSY = { label: "Stop answer", onStop: fn() };

/**
 * A phone's panel while Hephaestus answers, asked from open work. The work, Stop and Send do not
 * fit on one row, so Stop and Send wrap below the work rather than over its remove control.
 */
export const PhoneBusyWithWork = meta.story({
	args: { stop: BUSY, context: askedAbout("About Pull request #482") },
	decorators: [PhonePanel],
	play: keepsControlsApart("About Pull request #482"),
});

/** A name of work longer than the row shortens, and its remove control stays whole and reachable. */
export const PhoneBusyWithLongWork = meta.story({
	args: {
		stop: BUSY,
		context: askedAbout("About Retry a charge that the provider refused · retry-policy.ts:42"),
	},
	decorators: [PhonePanel],
	play: keepsControlsApart("About Retry a charge that the provider refused · retry-policy.ts:42"),
});

/** The page tools find the composer by its name and write in it; Send stays the person's to press. */
export const FoundByPageTools = meta.story({
	play: async ({ args, canvas }) => {
		const { agent } = await pageBridge();
		await expect(await toolsOnPage(agent).query({ kind: "textarea" })).toMatchObject([
			{ component: "textarea", label: "Message Hephaestus" },
		]);
		const written = await agent.act({
			steps: [
				{ ref: "Message Hephaestus", action: "setValue", args: ["What should I read first?"] },
			],
		});
		await expect(written).toMatchObject({ ok: true });
		await waitFor(async () => {
			await expect(canvas.getByRole("textbox", { name: "Message Hephaestus" })).toHaveValue(
				"What should I read first?",
			);
		});
		await expect(await agent.query({ text: "Send message" })).toMatchObject([
			{ component: "button", label: "Send message" },
		]);
		// ADR 0170: page tools write values and never press, so sending stays the person's.
		const sent = await agent.act({ steps: [{ ref: "Send message", action: "press" }] });
		await expect(sent).toMatchObject({ ok: false });
		await expect(args.onSend).not.toHaveBeenCalled();
	},
});
