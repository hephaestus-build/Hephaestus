import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";

import alicePhoto from "@/assets/alice_developer.jpg";
import { Avatar, AvatarFallback, AvatarImage } from "@/components/ui/avatar";
import { Bubble, BubbleContent } from "@/components/ui/bubble";
import {
	MessageGroup,
	MessageFooter,
	Message,
	MessageAvatar,
	MessageContent,
	MessageHeader,
} from "@/components/ui/message";
import { expectNoPageOverflow } from "@/stories/reflow";

const message =
	"I moved the shared setup into a helper so the next test can focus on the review decision.";

const meta = preview.meta({
	component: Message,
	subcomponents: { MessageGroup, MessageAvatar, MessageContent, MessageFooter, MessageHeader },
	parameters: { layout: "padded", controls: { include: ["align", "children"] } },
	argTypes: {
		align: { control: "inline-radio", options: ["start", "end"] },
		children: { control: "text" },
	},
	decorators: [
		(Story) => (
			<div className="mx-auto max-w-lg">
				<Story />
			</div>
		),
	],
	globals: { viewport: { value: "reflow" } },
	args: {
		align: "start",
		role: "article",
		"aria-labelledby": "message-author",
		children: message,
	},
	render: ({ children, ...args }) => (
		<Message {...args}>
			<MessageAvatar aria-hidden>
				<Avatar>
					<AvatarImage alt="" src={alicePhoto} />
					<AvatarFallback>AD</AvatarFallback>
				</Avatar>
			</MessageAvatar>
			<MessageHeader>
				<bdi id={args["aria-labelledby"]}>Alice Developer</bdi>
				<time dateTime="2026-11-10T14:31">2:31 pm</time>
			</MessageHeader>
			<MessageContent>
				<Bubble align={args.align} variant="muted">
					<BubbleContent dir="auto" render={<p />}>
						{children}
					</BubbleContent>
				</Bubble>
			</MessageContent>
		</Message>
	),
});

export const LongMessage = meta.story({
	play: async ({ canvas }) => {
		const article = canvas.getByRole("article", { name: "Alice Developer" });
		const author = within(article).getByText("Alice Developer");
		const content = within(article).getByText(message);
		// The frame, not the photo: UI SDK keeps the photo at 1 px until it has loaded.
		const frame = article.querySelector('[data-slot="message-avatar"]');
		if (frame === null) {
			throw new Error("The message has no avatar.");
		}
		const avatar = frame.getBoundingClientRect();
		const name = author.getBoundingClientRect();
		await expect(
			Math.abs(name.top + name.height / 2 - avatar.top - avatar.height / 2),
		).toBeLessThan(2);
		await expect(name.left).toBeCloseTo(content.getBoundingClientRect().left, 0);
		const text = document.createRange();
		text.selectNodeContents(content);

		await expect(article).toHaveAttribute("data-align", "start");
		await expect(content.compareDocumentPosition(author)).toBe(Node.DOCUMENT_POSITION_PRECEDING);
		await expect(window.innerWidth).toBe(320);
		await expect(text.getClientRects().length).toBeGreaterThan(1);
		await expect(content.scrollWidth).toBeLessThanOrEqual(content.clientWidth + 1);
		await expectNoPageOverflow();
	},
});

const reply = "نقلت الإعداد المشترك إلى مكان واحد كي يركّز الاختبار التالي على قرار المراجعة.";

export const RightToLeft = meta.story({
	args: {
		align: "start",
		"aria-labelledby": "reply-author",
		dir: "rtl",
		lang: "ar",
		children: reply,
	},
	play: async ({ canvas }) => {
		const article = canvas.getByRole("article", { name: "Alice Developer" });
		const photo = await within(article).findByAltText("");
		const avatar = photo.closest("[data-slot=message-avatar]");
		const author = within(article).getByText("Alice Developer");
		const content = within(article).getByText(reply);

		await expect(article).toHaveAttribute("data-align", "start");
		await expect(avatar).toHaveAttribute("aria-hidden", "true");
		await expect(getComputedStyle(content).direction).toBe("rtl");
		await expect(avatar?.getBoundingClientRect().left).toBeGreaterThanOrEqual(
			content.getBoundingClientRect().right,
		);
		await expect(content.compareDocumentPosition(author)).toBe(Node.DOCUMENT_POSITION_PRECEDING);
		await expectNoPageOverflow();
	},
});

/** Keep the timestamp with the outgoing message as it wraps. */
export const Exchange = meta.story({
	args: { align: "end", children: "I updated the example." },
	render: ({ align, children }) => (
		<MessageGroup>
			<Message>
				<MessageAvatar aria-hidden>AD</MessageAvatar>
				<MessageHeader>Alice Developer</MessageHeader>
				<MessageContent>
					<Bubble variant="muted">
						<BubbleContent>Could you add an example to the guide?</BubbleContent>
					</Bubble>
				</MessageContent>
			</Message>
			<Message align={align}>
				<MessageContent>
					<Bubble align={align}>
						<BubbleContent>{children}</BubbleContent>
					</Bubble>
					<MessageFooter>
						<time dateTime="2026-11-10T14:32">2:32 pm</time>
					</MessageFooter>
				</MessageContent>
			</Message>
		</MessageGroup>
	),
});

export const DarkMode = meta.story({
	...Exchange.input,
	globals: { theme: "dark", viewport: { value: "reflow" } },
});

/** Follow-ups keep the text column and omit the repeated photo. */
export const FollowUp = meta.story({
	render: ({ children, align }) => (
		<MessageGroup>
			<Message align={align}>
				<MessageAvatar aria-hidden>AD</MessageAvatar>
				<MessageHeader>Alice Developer</MessageHeader>
				<MessageContent>I updated the tests.</MessageContent>
			</Message>
			<Message align={align}>
				<MessageAvatar aria-hidden />
				<MessageContent>{children}</MessageContent>
			</Message>
		</MessageGroup>
	),
	play: async ({ canvas }) => {
		const first = canvas.getByText("I updated the tests.").getBoundingClientRect();
		const followUp = canvas.getByText(message).getBoundingClientRect();
		await expect(followUp.left).toBeCloseTo(first.left, 0);
		await expect(followUp.top).toBeGreaterThan(first.bottom);
		await expectNoPageOverflow();
	},
});
