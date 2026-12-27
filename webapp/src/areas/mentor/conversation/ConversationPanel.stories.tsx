import { useRef, useState } from "react";
import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { RemovableToken } from "@/components/patterns/results/RemovableToken";
import { Button } from "@/components/ui/button";
import { expectDismissed, expectSettledVisible } from "@/stories/overlay";

import { ConversationComposer } from "./ConversationComposer";
import { ConversationMessage } from "./ConversationMessage";
import { ConversationPanel, type ConversationPanelProps } from "./ConversationPanel";
import { ConversationTimeline } from "./ConversationTimeline";
import {
	CONVERSATION,
	DEVELOPER,
	ready,
	SLACK_ANSWER,
	SLACK_QUESTION,
	WORKSPACE_SLUG,
} from "./fixtures";

/** Long enough to scroll in the panel, so the jump to the end has somewhere to go. */
const LONG_CONVERSATION = [
	...CONVERSATION.map((entry) => ({
		...entry,
		id: `earlier-${entry.id}`,
		seq: entry.seq - 100,
		...(entry.turnId === undefined ? {} : { turnId: `earlier-${entry.turnId}` }),
		...(entry.requestId === undefined ? {} : { requestId: `earlier-${entry.requestId}` }),
	})),
	...CONVERSATION,
];

function threadTimeline() {
	return (
		<ConversationTimeline
			label="Thread"
			workspaceSlug={WORKSPACE_SLUG}
			state={ready({ entries: [{ ...SLACK_ANSWER, parentEntryId: SLACK_QUESTION.id }] })}
			developer={DEVELOPER}
			lead={<ConversationMessage message={SLACK_QUESTION} developer={DEVELOPER} />}
			composer={
				<ConversationComposer label="Reply in thread" placeholder="Reply in thread" onSend={fn()} />
			}
		/>
	);
}

const conversation = (
	<ConversationTimeline
		label="Your conversation"
		workspaceSlug={WORKSPACE_SLUG}
		state={ready({ entries: LONG_CONVERSATION })}
		developer={DEVELOPER}
		threadActions={() => ({ onRead: fn(), onReply: fn() })}
		composer={
			<ConversationComposer
				focusOnMount
				label="Message Hephaestus"
				placeholder="Message Hephaestus"
				onSend={fn()}
				context={
					<RemovableToken
						label="From Practice profile"
						removeLabel="Do not send this page with your message"
						onRemove={fn()}
					/>
				}
			/>
		}
	/>
);

function OnPage({
	canOpenThread = false,
	...args
}: ConversationPanelProps & { canOpenThread?: boolean }) {
	const [open, setOpen] = useState(args.open);
	const [reading, setReading] = useState(false);
	const summary = useRef<HTMLButtonElement>(null);
	const trigger = useRef<HTMLButtonElement>(null);
	return (
		<main className="p-8">
			<Button ref={trigger} onClick={() => setOpen(true)}>
				Ask about this page
			</Button>
			<ConversationPanel
				{...args}
				returnFocus={trigger}
				open={open}
				onOpenChange={(next) => {
					setOpen(next);
					args.onOpenChange(next);
				}}
				thread={
					reading
						? {
								focusTitle: true,
								opener: summary,
								onBack: () => {
									setReading(false);
								},
							}
						: args.thread
				}
			>
				{canOpenThread && !reading ? (
					<Button ref={summary} variant="link" onClick={() => setReading(true)}>
						1 reply
					</Button>
				) : (
					args.children
				)}
			</ConversationPanel>
		</main>
	);
}

const meta = preview.meta({
	component: ConversationPanel,
	parameters: { layout: "fullscreen" },
	args: { open: false, onOpenChange: fn(), onOpenInConversation: fn(), children: conversation },
	render: (args) => <OnPage {...args} />,
});

/** The draft takes focus on open. Closing the panel returns to the action that opened it. */
export const Open = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const button = canvas.getByRole("button", { name: "Ask about this page" });
		await userEvent.tab();
		await expect(button).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		const panel = await screen.findByRole("dialog", { name: /Hephaestus/u });
		await expectSettledVisible(panel);
		await expect(within(panel).getByRole("textbox", { name: "Message Hephaestus" })).toHaveFocus();
		// UI SDK locks whichever of `html` and `body` scrolls the page.
		await expect(
			[document.documentElement, document.body].some(
				(element) => getComputedStyle(element).overflow === "hidden",
			),
		).toBe(true);
		await userEvent.click(screen.getByRole("button", { name: "Open full page" }));
		await expect(args.onOpenInConversation).toHaveBeenCalledOnce();
		await userEvent.click(screen.getByRole("button", { name: "Close Ask Hephaestus" }));
		await expect(args.onOpenChange).toHaveBeenCalledWith(false);
		await expectDismissed();
		await waitFor(async () => expect(button).toHaveFocus());
	},
});

/**
 * On a tablet the panel stays one column of at most 28rem. A thread replaces the conversation in it
 * rather than squeezing beside it, its title takes focus, and Back returns to the conversation.
 */
export const ThreadOnTablet = meta.story({
	args: { children: threadTimeline() },
	globals: { viewport: { value: "tablet" } },
	render: (args) => <OnPage {...args} canOpenThread />,
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Ask about this page" }));
		await userEvent.click(await screen.findByRole("button", { name: "1 reply" }));
		const panel = await screen.findByRole("dialog", { name: "Thread" });
		await expectSettledVisible(panel);
		await expect(panel.getBoundingClientRect().width).toBeLessThanOrEqual(28 * 16);
		await waitFor(async () => {
			await expect(within(panel).getByRole("heading", { name: "Thread" })).toHaveFocus();
		});
		await expect(within(panel).getByRole("textbox", { name: "Reply in thread" })).toBeVisible();
		await userEvent.click(within(panel).getByRole("button", { name: "Back to the conversation" }));
		await waitFor(async () =>
			expect(screen.getByRole("button", { name: "1 reply" })).toHaveFocus(),
		);
	},
});

/** A thread is pushed over the conversation; Back returns to it. */
export const ThreadPushed = meta.story({
	args: {
		thread: { onBack: fn(), focusTitle: false },
		children: threadTimeline(),
	},
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Ask about this page" }));
		const panel = await screen.findByRole("dialog", { name: "Thread" });
		await expectSettledVisible(panel);
		await userEvent.click(screen.getByRole("button", { name: "Back to the conversation" }));
		await expect(args.thread?.onBack).toHaveBeenCalledOnce();
	},
});

/**
 * Escape takes one level at a time, as a stack of detail drawers does: out of the thread to the
 * conversation, then out of the panel. Closing the whole panel from a thread would lose the
 * reader's place one press too early.
 */
export const EscapeInThread = meta.story({
	args: { children: threadTimeline() },
	render: (args) => <OnPage {...args} canOpenThread />,
	play: async ({ canvas, userEvent }) => {
		const button = canvas.getByRole("button", { name: "Ask about this page" });
		await userEvent.click(button);
		await userEvent.click(await screen.findByRole("button", { name: "1 reply" }));
		await expectSettledVisible(await screen.findByRole("dialog", { name: "Thread" }));
		await userEvent.keyboard("{Escape}");
		await waitFor(async () =>
			expect(screen.getByRole("button", { name: "1 reply" })).toHaveFocus(),
		);
		await expect(screen.getByRole("dialog", { name: /^Ask Hephaestus/u })).toBeVisible();
		await userEvent.keyboard("{Escape}");
		await expectDismissed();
		await waitFor(async () => expect(button).toHaveFocus());
	},
});
