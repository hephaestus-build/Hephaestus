import { ArrowUpToLineIcon, MessagesSquareIcon } from "lucide-react";
import { useState } from "react";
import { expect, spyOn, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { cn } from "cn";
import alicePhoto from "@/assets/alice_developer.jpg";
import { Avatar, AvatarFallback, AvatarImage } from "@/components/ui/avatar";
import { Bubble, BubbleContent } from "@/components/ui/bubble";
import { Button } from "@/components/ui/button";
import {
	Empty as EmptyState,
	EmptyHeader,
	EmptyMedia,
	EmptyTitle,
	EmptyDescription,
} from "@/components/ui/empty";
import { Message, MessageAvatar, MessageContent, MessageHeader } from "@/components/ui/message";
import { expectNoPageOverflow } from "@/stories/reflow";
import { nextFrame } from "@/test/async";

import {
	MessageScroller,
	MessageScrollerButton,
	MessageScrollerContent,
	MessageScrollerItem,
	MessageScrollerProvider,
	MessageScrollerViewport,
	useMessageScroller,
} from "./message-scroller";

const PEEK = 64;

interface Row {
	id: string;
	text: string;
	anchor?: boolean;
	/** A height class in place of `h-24`, for a row that grows as an answer streams. */
	height?: string;
}

const rowsOf = (count: number, prefix = "m"): Row[] =>
	Array.from({ length: count }, (_, index) => ({
		id: `${prefix}-${index}`,
		text: `Message ${prefix} ${index}`,
		anchor: index % 6 === 0,
	}));

/** Rows tall enough that a few fill the view. With `actions`, each row holds a button, as a message holds Copy. */
function Rows({ rows, actions = false }: { rows: Row[]; actions?: boolean }) {
	return (
		<MessageScrollerContent className="gap-4 p-4">
			{rows.map((row) => (
				<MessageScrollerItem
					key={row.id}
					messageId={row.id}
					scrollAnchor={row.anchor}
					className={cn(row.height ?? "h-24", "rounded-md border bg-card p-3")}
				>
					{row.text}
					{actions && <Button size="sm">Copy {row.id}</Button>}
				</MessageScrollerItem>
			))}
		</MessageScrollerContent>
	);
}

function Scroller({ rows, actions = false }: { rows: Row[]; actions?: boolean }) {
	return (
		<MessageScrollerProvider anchorPeek={PEEK}>
			<MessageScroller>
				<MessageScrollerViewport aria-label="Messages">
					<Rows rows={rows} actions={actions} />
				</MessageScrollerViewport>
				<MessageScrollerButton />
			</MessageScroller>
		</MessageScrollerProvider>
	);
}

const meta = preview.meta({
	component: MessageScroller,
	subcomponents: {
		MessageScrollerProvider,
		MessageScrollerViewport,
		MessageScrollerContent,
		MessageScrollerItem,
		MessageScrollerButton,
	},
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	render: () => <Scroller rows={rowsOf(30)} />,
	decorators: [
		(Story) => (
			<div className="mx-auto h-96 max-w-xl rounded-xl border bg-card">
				<Story />
			</div>
		),
	],
});

const distanceFromEnd = (viewport: HTMLElement) =>
	viewport.scrollHeight - viewport.scrollTop - viewport.clientHeight;

const offsetOf = (row: HTMLElement, viewport: HTMLElement) =>
	row.getBoundingClientRect().top - viewport.getBoundingClientRect().top;

/** Waits until the scroll offset and the content height are the same over two frames. */
async function viewHeldStill(viewport: HTMLElement) {
	await waitFor(async () => {
		const before = [viewport.scrollTop, viewport.scrollHeight];
		await nextFrame();
		await nextFrame();
		await expect([viewport.scrollTop, viewport.scrollHeight]).toStrictEqual(before);
	});
}

const discussion = [
	["09:12", "What should I put in the pull request description?"],
	[
		"09:13",
		"Start with what a reader would notice. What happens when someone chooses a file and then goes back to the list?",
	],
	["09:14", "They lose their place and have to find the file again."],
	[
		"09:15",
		"That gives you the first sentence. Now describe what changed and how the reviewer can check it.",
	],
	["09:17", "The list now opens at the last selected file. How do I show that?"],
	[
		"09:18",
		"Give the reviewer a short test. Open a file near the end of the list, go back, then check that the same file is still in view.",
	],
] as const;

function FirstQuestion() {
	const { scrollToMessage } = useMessageScroller();
	return (
		<Button variant="ghost" size="sm" onClick={() => scrollToMessage(discussion[0][0])}>
			<ArrowUpToLineIcon aria-hidden />
			First question
		</Button>
	);
}

/** Jump to the first question. The arrow takes you back to the latest reply. */
export const Conversation = meta.story({
	render: (args) => (
		<MessageScrollerProvider>
			<div className="flex h-full flex-col">
				<div className="flex flex-wrap items-center justify-between gap-1 border-b px-3 py-2">
					<h2 className="text-sm font-medium">Pull request notes</h2>
					<FirstQuestion />
				</div>
				<MessageScroller {...args} className="flex-1 rounded-b-xl">
					<MessageScrollerViewport aria-label="Messages">
						<MessageScrollerContent className="gap-5 p-4">
							{discussion.map(([time, text], index) => {
								const question = index % 2 === 0;
								return (
									<MessageScrollerItem key={time} messageId={time} scrollAnchor={question}>
										<Message align={question ? "end" : "start"}>
											{!question && (
												<MessageAvatar aria-hidden>
													<Avatar>
														<AvatarImage src={alicePhoto} alt="" />
														<AvatarFallback>AD</AvatarFallback>
													</Avatar>
												</MessageAvatar>
											)}
											<MessageContent>
												<MessageHeader>
													{question ? "You" : "Alice"}
													<time dateTime={time}>{time}</time>
												</MessageHeader>
												<Bubble variant={question ? "muted" : "ghost"}>
													<BubbleContent render={<p />}>{text}</BubbleContent>
												</Bubble>
											</MessageContent>
										</Message>
									</MessageScrollerItem>
								);
							})}
						</MessageScrollerContent>
					</MessageScrollerViewport>
					<MessageScrollerButton />
				</MessageScroller>
			</div>
		</MessageScrollerProvider>
	),
	play: async ({ canvas }) => {
		const viewport = canvas.getByRole("region", { name: "Messages" });
		await viewHeldStill(viewport);
		await expect(viewport.scrollTop).toBeGreaterThan(0);
		await expectNoPageOverflow();
	},
});

/**
 * Opens at the last anchor, with a peek of the row above it in view. That row and the rows after it
 * are taller than the view, so the end is further down.
 */
export const OpensAtTheLastAnchor = meta.story({
	tags: ["!dev", "!autodocs"],
	play: async ({ canvas }) => {
		const viewport = canvas.getByRole("region", { name: "Messages" });
		const anchor = canvas.getByText("Message m 24");
		await waitFor(async () => {
			await expect(Math.round(offsetOf(anchor, viewport))).toBe(PEEK);
		});
		await viewHeldStill(viewport);
		await expect(viewport.scrollTop).toBeGreaterThan(0);
		await expect(canvas.getByRole("log")).toBeVisible();
	},
});

/** The last anchor and what follows it fit in the view: the list opens at its end. */
export const OpensAtTheEndWhenTheLastTurnFits = meta.story({
	tags: ["!dev", "!autodocs"],
	render: () => <Scroller rows={[...rowsOf(30).slice(0, 29), ...rowsOf(2, "tail")]} />,
	play: async ({ canvas }) => {
		const viewport = canvas.getByRole("region", { name: "Messages" });
		await waitFor(async () => {
			await expect(viewport.scrollTop).toBeGreaterThan(0);
		});
		await viewHeldStill(viewport);
		await expect(distanceFromEnd(viewport)).toBeLessThanOrEqual(1);
		await expect(
			canvas.getByRole("button", { name: "Scroll to end", hidden: true }),
		).toHaveAttribute("inert");
	},
});

/** Without rows there is nothing to scroll to: the log is empty, and the end button is out of reach. */
export const Empty = meta.story({
	render: (args) => (
		<MessageScrollerProvider>
			<MessageScroller {...args}>
				<MessageScrollerViewport aria-label="Messages" className="grid items-center">
					<EmptyState>
						<EmptyHeader>
							<EmptyMedia variant="icon">
								<MessagesSquareIcon aria-hidden />
							</EmptyMedia>
							<EmptyTitle>Start a conversation</EmptyTitle>
							<EmptyDescription>Ask Hephaestus a question about your work.</EmptyDescription>
						</EmptyHeader>
					</EmptyState>
					<MessageScrollerContent>{null}</MessageScrollerContent>
				</MessageScrollerViewport>
				<MessageScrollerButton />
			</MessageScroller>
		</MessageScrollerProvider>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("log")).toBeVisible();
		await expect(canvas.getByText("Start a conversation")).toBeVisible();
		const region = canvas.getByRole("region", { name: "Messages" });
		await viewHeldStill(region);
		await expect(region.scrollHeight).toBe(region.clientHeight);
		await expect(
			canvas.getByRole("button", { name: "Scroll to end", hidden: true }),
		).toHaveAttribute("inert");
	},
});

/** Scrolling up brings the end button, and it takes the reader back to the end. */
export const ScrollToEnd = meta.story({
	tags: ["!dev", "!autodocs"],
	play: async ({ canvas, userEvent }) => {
		const viewport = canvas.getByRole("region", { name: "Messages" });
		const button = canvas.getByRole("button", { name: "Scroll to end", hidden: true });
		await viewHeldStill(viewport);
		// It opens at the last anchor, and more rows follow.
		await expect(button).toHaveAttribute("data-visible");
		await userEvent.click(button);
		await waitFor(async () => {
			await expect(distanceFromEnd(viewport)).toBeLessThanOrEqual(1);
			await expect(button).not.toHaveAttribute("data-visible");
		});
		await expect(button).toHaveAttribute("inert");
		viewport.scrollTop = 0;
		await waitFor(async () => {
			await expect(button).toHaveAttribute("data-visible");
		});
		await expect(canvas.getByRole("button", { name: "Scroll to end" })).toBe(button);
	},
});

/**
 * The end button, pressed with the keyboard, keeps focus in the list: the button hides, and focus would
 * otherwise fall back to the page.
 */
export const ScrollToEndByKeyboard = meta.story({
	tags: ["!dev", "!autodocs"],
	play: async ({ canvas, userEvent }) => {
		const viewport = canvas.getByRole("region", { name: "Messages" });
		const button = canvas.getByRole("button", { name: "Scroll to end", hidden: true });
		await viewHeldStill(viewport);
		await waitFor(async () => {
			await expect(button).toHaveAttribute("data-visible");
		});
		button.focus();
		await expect(button).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await waitFor(async () => {
			await expect(distanceFromEnd(viewport)).toBeLessThanOrEqual(1);
			await expect(button).not.toHaveAttribute("data-visible");
		});
		await expect(viewport).toHaveFocus();
	},
});

/** Messages with nothing to focus: the list that scrolls is a Tab stop, so a keyboard reader can scroll it. */
export const ListIsATabStopWithoutFocusableRows = meta.story({
	tags: ["!dev", "!autodocs"],
	play: async ({ canvas }) => {
		const viewport = canvas.getByRole("region", { name: "Messages" });
		await viewHeldStill(viewport);
		await expect(viewport).toHaveAttribute("tabindex", "0");
	},
});

/** Messages that hold a button, as each message holds Copy: Tab reaches the buttons, and the list is no stop of its own. */
export const ListIsNoTabStopWithFocusableRows = meta.story({
	tags: ["!dev", "!autodocs"],
	render: () => <Scroller rows={rowsOf(30)} actions />,
	play: async ({ canvas, userEvent }) => {
		const viewport = canvas.getByRole("region", { name: "Messages" });
		await viewHeldStill(viewport);
		await expect(viewport).not.toHaveAttribute("tabindex");
		await userEvent.tab();
		await expect(viewport).not.toHaveFocus();
		await expect(viewport.contains(document.activeElement)).toBe(true);
	},
});

function SendsAQuestion() {
	const [sent, setSent] = useState(false);
	const [streamed, setStreamed] = useState(false);
	const rows: Row[] = sent
		? [
				...rowsOf(30),
				{ id: "question", text: "A short question", anchor: true },
				{ id: "answer", text: "A short answer", height: streamed ? "h-12" : "h-8" },
			]
		: rowsOf(30);
	return (
		<div className="flex h-full flex-col">
			<div className="flex gap-2">
				<Button variant="outline" onClick={() => setSent(true)}>
					Send
				</Button>
				<Button variant="outline" onClick={() => setStreamed(true)}>
					Stream more
				</Button>
			</div>
			<div className="min-h-0 flex-1">
				<Scroller rows={rows} />
			</div>
		</div>
	);
}

/**
 * A short answer under a sent question leaves room below it. A reader who scrolls up a little still
 * sees the whole answer, so there is nothing to jump to: the end button stays away. Further up, where
 * the answer leaves the view, it comes.
 */
export const ScrollingUpFromAShortAnswer = meta.story({
	tags: ["!dev", "!autodocs"],
	render: () => <SendsAQuestion />,
	play: async ({ canvas, userEvent }) => {
		const viewport = canvas.getByRole("region", { name: "Messages" });
		const button = canvas.getByRole("button", { name: "Scroll to end", hidden: true });
		await viewHeldStill(viewport);
		await userEvent.click(canvas.getByRole("button", { name: "Send" }));
		const answer = await canvas.findByText("A short answer");
		await viewHeldStill(viewport);
		const room = viewport.querySelector<HTMLElement>("[data-slot=message-log-room]");
		await expect(room?.offsetHeight ?? 0).toBeGreaterThan(40);
		const bottomOf = (element: HTMLElement) =>
			element.getBoundingClientRect().bottom - viewport.getBoundingClientRect().top;
		await expect(bottomOf(answer)).toBeLessThan(viewport.clientHeight);
		// A little up: the answer is still whole in view. The scroll comes with no wheel, touch or key, as
		// a focus move or find in page does, and it still lets go of the question.
		viewport.scrollTop -= 20;
		await viewHeldStill(viewport);
		await expect(bottomOf(answer)).toBeLessThan(viewport.clientHeight);
		await expect(button).not.toHaveAttribute("data-visible");
		await expect(button).toHaveAttribute("inert");
		// The answer streams on with no scroll event; it still ends in view, so the button stays away.
		const answerTop = answer.getBoundingClientRect().top;
		await userEvent.click(canvas.getByRole("button", { name: "Stream more" }));
		await waitFor(async () => {
			await expect(answer.offsetHeight).toBe(48);
		});
		await viewHeldStill(viewport);
		await expect(answer.getBoundingClientRect().top).toBeCloseTo(answerTop, 0);
		await expect(bottomOf(answer)).toBeLessThan(viewport.clientHeight);
		await expect(button).not.toHaveAttribute("data-visible");
		// Far up: the answer is out of view.
		viewport.scrollTop -= 600;
		await waitFor(async () => {
			await expect(button).toHaveAttribute("data-visible");
		});
	},
});

function LateLayoutAbove() {
	const [sent, setSent] = useState(false);
	const [grown, setGrown] = useState<"none" | "far" | "peek">("none");
	const heightOf = (id: string) =>
		(id === "m-2" && grown !== "none") || (id === "m-29" && grown === "peek") ? "h-48" : undefined;
	const rows: Row[] = [
		...rowsOf(30).map((row) => ({ ...row, height: heightOf(row.id) })),
		...(sent
			? [
					{ id: "question", text: "A question", anchor: true },
					{ id: "answer", text: "An answer", height: "h-8" },
				]
			: []),
	];
	return (
		<div className="flex h-full flex-col">
			<div className="flex gap-2">
				<Button variant="outline" onClick={() => setSent(true)}>
					Send
				</Button>
				<Button variant="outline" onClick={() => setGrown("far")}>
					Grow a row far above
				</Button>
				<Button variant="outline" onClick={() => setGrown("peek")}>
					Grow the row above
				</Button>
			</div>
			<div className="min-h-0 flex-1">
				<Scroller rows={rows} />
			</div>
		</div>
	);
}

/**
 * A row above the held question changes height, as an image that loads late does. The browser's scroll
 * anchoring keeps the view still with a scroll of its own, and the question stays held: when the row
 * right above it grows next, the view puts the question back near the top.
 */
export const LateLayoutAboveKeepsTheQuestion = meta.story({
	tags: ["!dev", "!autodocs"],
	render: () => <LateLayoutAbove />,
	play: async ({ canvas, userEvent }) => {
		const viewport = canvas.getByRole("region", { name: "Messages" });
		await viewHeldStill(viewport);
		await userEvent.click(canvas.getByRole("button", { name: "Send" }));
		const question = await canvas.findByText("A question");
		await viewHeldStill(viewport);
		const held = offsetOf(question, viewport);
		await expect(held).toBeCloseTo(PEEK, -1);
		const scrolled = viewport.scrollTop;
		await userEvent.click(canvas.getByRole("button", { name: "Grow a row far above" }));
		await viewHeldStill(viewport);
		await expect(viewport.scrollTop).toBeGreaterThan(scrolled);
		await expect(Math.abs(offsetOf(question, viewport) - held)).toBeLessThanOrEqual(1);
		await userEvent.click(canvas.getByRole("button", { name: "Grow the row above" }));
		await viewHeldStill(viewport);
		await expect(Math.abs(offsetOf(question, viewport) - held)).toBeLessThanOrEqual(1);
	},
});

/** Under reduced motion, the end button jumps at once. */
export const ScrollToEndUnderReducedMotion = meta.story({
	tags: ["!dev", "!autodocs"],
	beforeEach: () => {
		const scrollTo = spyOn(HTMLElement.prototype, "scrollTo");
		const matchMedia = window.matchMedia.bind(window);
		const media = spyOn(window, "matchMedia").mockImplementation((query: string) =>
			matchMedia(query === "(prefers-reduced-motion: reduce)" ? "all" : query),
		);
		return () => {
			scrollTo.mockRestore();
			media.mockRestore();
		};
	},
	play: async ({ canvas, userEvent }) => {
		const viewport = canvas.getByRole("region", { name: "Messages" });
		await viewHeldStill(viewport);
		viewport.scrollTop = 0;
		const button = canvas.getByRole("button", { name: "Scroll to end", hidden: true });
		await waitFor(async () => {
			await expect(button).toHaveAttribute("data-visible");
		});
		await userEvent.click(button);
		await expect(distanceFromEnd(viewport)).toBeLessThanOrEqual(1);
	},
});

function OlderRows() {
	const [older, setOlder] = useState(false);
	const rows = older
		? [...rowsOf(10, "older").map((row) => ({ ...row, anchor: false })), ...rowsOf(30)]
		: rowsOf(30);
	return (
		<div className="flex h-full flex-col">
			<Button variant="outline" onClick={() => setOlder(true)}>
				Load older
			</Button>
			<div className="min-h-0 flex-1">
				<Scroller rows={rows} />
			</div>
		</div>
	);
}

/** Rows that arrive above leave what the reader looks at where it is. */
export const OlderRowsKeepPlace = meta.story({
	tags: ["!dev", "!autodocs"],
	render: () => <OlderRows />,
	play: async ({ canvas, userEvent }) => {
		const viewport = canvas.getByRole("region", { name: "Messages" });
		const row = canvas.getByText("Message m 24");
		await viewHeldStill(viewport);
		viewport.scrollTop -= 100;
		await nextFrame();
		await viewHeldStill(viewport);
		const before = offsetOf(row, viewport);
		await userEvent.click(canvas.getByRole("button", { name: "Load older" }));
		await canvas.findByText("Message older 0");
		await viewHeldStill(viewport);
		await expect(Math.abs(offsetOf(row, viewport) - before)).toBeLessThanOrEqual(1);
	},
});

function JumpToRow() {
	const { scrollToMessage } = useMessageScroller();
	return (
		<Button variant="outline" onClick={() => scrollToMessage("m-10")}>
			Go to 10
		</Button>
	);
}

/** A message comes to the top of the view. */
export const ScrollsToAMessage = meta.story({
	tags: ["!dev", "!autodocs"],
	render: () => (
		<div className="flex h-full flex-col">
			<MessageScrollerProvider anchorPeek={PEEK}>
				<JumpToRow />
				<div className="min-h-0 flex-1">
					<MessageScroller>
						<MessageScrollerViewport aria-label="Messages">
							<Rows rows={rowsOf(30)} />
						</MessageScrollerViewport>
					</MessageScroller>
				</div>
			</MessageScrollerProvider>
		</div>
	),
	play: async ({ canvas, userEvent }) => {
		const viewport = canvas.getByRole("region", { name: "Messages" });
		await viewHeldStill(viewport);
		await userEvent.click(canvas.getByRole("button", { name: "Go to 10" }));
		const row = canvas.getByText("Message m 10");
		await waitFor(async () => {
			await expect(Math.abs(offsetOf(row, viewport))).toBeLessThan(2);
		});
	},
});

function RowsArriveLater() {
	const [loaded, setLoaded] = useState(false);
	return (
		<div className="flex h-full flex-col">
			<MessageScrollerProvider anchorPeek={PEEK}>
				<div className="flex gap-2">
					<JumpToRow />
					<Button variant="outline" onClick={() => setLoaded(true)}>
						Load
					</Button>
				</div>
				<div className="min-h-0 flex-1">
					<MessageScroller>
						<MessageScrollerViewport aria-label="Messages">
							<Rows rows={loaded ? rowsOf(30) : []} />
						</MessageScrollerViewport>
					</MessageScroller>
				</div>
			</MessageScrollerProvider>
		</div>
	);
}

/** Asked before its row is there, as a link opens before the first page, the jump waits for the row. */
export const ScrollsToAMessageThatArrivesLater = meta.story({
	tags: ["!dev", "!autodocs"],
	render: () => <RowsArriveLater />,
	play: async ({ canvas, userEvent }) => {
		const viewport = canvas.getByRole("region", { name: "Messages" });
		await userEvent.click(canvas.getByRole("button", { name: "Go to 10" }));
		await userEvent.click(canvas.getByRole("button", { name: "Load" }));
		const row = await canvas.findByText("Message m 10");
		await viewHeldStill(viewport);
		await expect(Math.abs(offsetOf(row, viewport))).toBeLessThan(2);
	},
});

function ListMountsAgain() {
	const [list, setList] = useState<"short" | "hidden" | "long">("short");
	return (
		<div className="flex h-full flex-col">
			<MessageScrollerProvider anchorPeek={PEEK}>
				<div className="flex gap-2">
					<JumpToRow />
					<Button variant="outline" onClick={() => setList("hidden")}>
						Hide
					</Button>
					<Button variant="outline" onClick={() => setList("long")}>
						Show
					</Button>
				</div>
				<div className="min-h-0 flex-1">
					<MessageScroller>
						<MessageScrollerViewport aria-label="Messages">
							{list !== "hidden" && <Rows rows={rowsOf(list === "short" ? 8 : 30)} />}
						</MessageScrollerViewport>
					</MessageScroller>
				</div>
			</MessageScrollerProvider>
		</div>
	);
}

/**
 * A list that mounts again under the same scroller opens at the last anchor like a new one. A jump
 * that still waited for its row in the old list does not move the new one.
 */
export const OpensAgainWhenTheListMountsAgain = meta.story({
	tags: ["!dev", "!autodocs"],
	render: () => <ListMountsAgain />,
	play: async ({ canvas, userEvent }) => {
		const viewport = canvas.getByRole("region", { name: "Messages" });
		await viewHeldStill(viewport);
		await userEvent.click(canvas.getByRole("button", { name: "Go to 10" }));
		await userEvent.click(canvas.getByRole("button", { name: "Hide" }));
		await userEvent.click(canvas.getByRole("button", { name: "Show" }));
		const anchor = await canvas.findByText("Message m 24");
		await waitFor(async () => {
			await expect(Math.round(offsetOf(anchor, viewport))).toBe(PEEK);
		});
	},
});

export const DarkMode = meta.story({
	...Conversation.input,
	play: async ({ canvas, userEvent }) => {
		const viewport = canvas.getByRole("region", { name: "Messages" });
		await viewHeldStill(viewport);
		await userEvent.click(canvas.getByRole("button", { name: "First question" }));
		const first = canvas.getByText(discussion[0][1]);
		await waitFor(async () => expect(offsetOf(first, viewport)).toBeGreaterThanOrEqual(0));
		const jump = canvas.getByRole("button", { name: "Scroll to end", hidden: true });
		await waitFor(async () => expect(jump).toHaveAttribute("data-visible"));
		await userEvent.click(jump);
		await waitFor(async () => expect(distanceFromEnd(viewport)).toBeLessThanOrEqual(1));
		await expectNoPageOverflow();
	},
	tags: ["!dev", "!autodocs"],
	globals: { theme: "dark", viewport: { value: "reflow" } },
});

/** A list that mounts in a hidden box, as a story or a panel can before it shows. */
function ShownLater() {
	const [shown, setShown] = useState(false);
	return (
		<div className="flex h-full flex-col">
			<MessageScrollerProvider anchorPeek={PEEK}>
				<div className="flex gap-2">
					<JumpToRow />
					<Button variant="outline" onClick={() => setShown(true)}>
						Show
					</Button>
				</div>
				<div className={cn("min-h-0 flex-1", !shown && "hidden")}>
					<MessageScroller>
						<MessageScrollerViewport aria-label="Messages">
							<Rows rows={rowsOf(30)} />
						</MessageScrollerViewport>
					</MessageScroller>
				</div>
			</MessageScrollerProvider>
		</div>
	);
}

/** A view without height has nothing to measure, so the list opens when the view gets one. */
export const OpensWhenItIsShown = meta.story({
	render: () => <ShownLater />,
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Show" }));
		const viewport = canvas.getByRole("region", { name: "Messages" });
		const anchor = canvas.getByText("Message m 24");
		await waitFor(async () => {
			await expect(Math.round(offsetOf(anchor, viewport))).toBe(PEEK);
		});
	},
});

/** A jump asked while the view is hidden waits for the view, as it waits for its row. */
export const ScrollsToAMessageOnceItIsShown = meta.story({
	render: () => <ShownLater />,
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Go to 10" }));
		await userEvent.click(canvas.getByRole("button", { name: "Show" }));
		const viewport = canvas.getByRole("region", { name: "Messages" });
		const row = canvas.getByText("Message m 10");
		await viewHeldStill(viewport);
		await expect(Math.abs(offsetOf(row, viewport))).toBeLessThan(2);
	},
});
