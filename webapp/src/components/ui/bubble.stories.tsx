import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";

import { Bubble, BubbleContent, BubbleGroup, BubbleReactions } from "@/components/ui/bubble";
import { expectNoPageOverflow } from "@/stories/reflow";

const longText = "74bb30bf510e3d88af1ef712c4a4e6d2038221f9a7f840b3ff4ebc9ccaa6d2cf";

const meta = preview.meta({
	component: Bubble,
	subcomponents: { BubbleGroup, BubbleContent, BubbleReactions },
	parameters: { layout: "padded", controls: { include: ["align", "variant"] } },
	argTypes: {
		align: { control: "inline-radio", options: ["start", "end"] },
		variant: {
			control: "select",
			options: ["default", "muted", "secondary", "tinted", "outline", "ghost", "destructive"],
		},
	},
	globals: { viewport: { value: "reflow" } },
	args: {
		role: "group",
		"aria-labelledby": "bubble-author",
		align: "start",
		variant: "muted",
		children: (
			<>
				<span id="bubble-author">Alice Developer</span>
				<BubbleContent render={<p />}>{longText}</BubbleContent>
			</>
		),
	},
	render: ({ dir, ...args }) => (
		<BubbleGroup dir={dir} role="group" aria-label="Conversation bubbles">
			<Bubble {...args} />
		</BubbleGroup>
	),
});

export const LongText = meta.story({
	play: async ({ canvas }) => {
		const bubble = canvas.getByRole("group", { name: "Alice Developer" });
		const author = within(bubble).getByText("Alice Developer");
		const content = within(bubble).getByText(longText);
		const text = document.createRange();
		text.selectNodeContents(content);

		await expect(content.compareDocumentPosition(author)).toBe(Node.DOCUMENT_POSITION_PRECEDING);
		await expect(bubble).toHaveAttribute("data-variant", "muted");
		await expect(window.innerWidth).toBe(320);
		await expect(text.getClientRects().length).toBeGreaterThan(1);
		await expect(content.scrollWidth).toBeLessThanOrEqual(content.clientWidth + 1);
		await expectNoPageOverflow();
	},
});

export const RightToLeft = meta.story({
	args: {
		align: "end",
		"aria-labelledby": "reply-author",
		dir: "rtl",
		lang: "ar",
		children: (
			<>
				<span id="reply-author">ليلى</span>
				<BubbleContent>اكتملت المراجعة</BubbleContent>
				<BubbleReactions>إعجابان</BubbleReactions>
			</>
		),
	},
	play: async ({ canvas }) => {
		const group = canvas.getByRole("group", { name: "Conversation bubbles" });
		const bubble = within(group).getByRole("group", { name: "ليلى" });
		const content = within(bubble).getByText("اكتملت المراجعة");
		const reactions = within(bubble).getByText("إعجابان");
		const bubbleBounds = bubble.getBoundingClientRect();
		const reactionBounds = reactions.getBoundingClientRect();

		await expect(bubble).toHaveAttribute("data-align", "end");
		await expect(reactions).toHaveAttribute("data-align", "end");
		await expect(getComputedStyle(content).direction).toBe("rtl");
		await expect(content).toBeVisible();
		await expect(bubbleBounds.left).toBeCloseTo(group.getBoundingClientRect().left, 0);
		await expect(reactionBounds.left - bubbleBounds.left).toBeLessThan(
			bubbleBounds.right - reactionBounds.right,
		);
		await expectNoPageOverflow();
	},
});

/** A pair of messages shows which speaker each side belongs to. */
export const DarkMode = meta.story({
	globals: { theme: "dark" },
	render: ({ align, variant }) => (
		<BubbleGroup>
			<Bubble align={align === "end" ? "start" : "end"}>
				<BubbleContent>Can you show me an example?</BubbleContent>
			</Bubble>
			<Bubble align={align} variant={variant}>
				<BubbleContent>Start with the smallest failing test.</BubbleContent>
			</Bubble>
		</BubbleGroup>
	),
});
