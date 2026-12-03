import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";

import { Bubble, BubbleContent } from "@/components/ui/bubble";
import { Message, MessageAvatar, MessageContent, MessageHeader } from "@/components/ui/message";
import { expectNoPageOverflow } from "@/stories/reflow";

const message =
	"I moved the shared setup into a helper so the next test can focus on the review decision.";

const meta = preview.meta({
	component: Message,
	parameters: { layout: "padded" },
	globals: { viewport: { value: "reflow" } },
	tags: ["autodocs"],
	args: {
		role: "article",
		"aria-labelledby": "message-author",
		children: message,
	},
	render: ({ children, ...args }) => (
		<Message {...args}>
			<MessageAvatar aria-hidden>AD</MessageAvatar>
			<MessageContent>
				<MessageHeader id="message-author">
					<bdi>Alice Developer</bdi>
				</MessageHeader>
				<Bubble variant="muted">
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
	args: { align: "start", dir: "rtl", lang: "ar", children: reply },
	play: async ({ canvas }) => {
		const article = canvas.getByRole("article", { name: "Alice Developer" });
		const avatar = within(article).getByText("AD");
		const author = within(article).getByText("Alice Developer");
		const content = within(article).getByText(reply);

		await expect(article).toHaveAttribute("data-align", "start");
		await expect(avatar).toHaveAttribute("aria-hidden", "true");
		await expect(getComputedStyle(content).direction).toBe("rtl");
		await expect(avatar.getBoundingClientRect().left).toBeGreaterThanOrEqual(
			content.getBoundingClientRect().right,
		);
		await expect(content.compareDocumentPosition(author)).toBe(Node.DOCUMENT_POSITION_PRECEDING);
		await expectNoPageOverflow();
	},
});
