import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";

import { Bubble, BubbleContent, BubbleGroup, BubbleReactions } from "@/components/ui/bubble";
import { contrastRatio } from "@/stories/contrast";
import { expectNoPageOverflow } from "@/stories/reflow";
import { themeColor } from "@/stories/theme-color";

const longText = "74bb30bf510e3d88af1ef712c4a4e6d2038221f9a7f840b3ff4ebc9ccaa6d2cf";

const meta = preview.meta({
	component: Bubble,
	parameters: { layout: "padded" },
	globals: { viewport: { value: "reflow" } },
	tags: ["autodocs"],
	args: {
		role: "group",
		"aria-labelledby": "bubble-author",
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
		dir: "rtl",
		lang: "ar",
		children: (
			<>
				<span id="bubble-author">ليلى</span>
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

const MENTOR_LINE = "Your tests describe the bug. Now let the fix make them pass.";

/** The mentor's voice: a heavy edge and the brand's offset shadow, with text at 4.5:1 or more. */
export const Speech = meta.story({
	args: {
		variant: "speech",
		children: (
			<>
				<span id="bubble-author">Hephaestus</span>
				<BubbleContent render={<p />}>{MENTOR_LINE}</BubbleContent>
			</>
		),
	},
	play: async ({ canvas }) => {
		const bubble = canvas.getByRole("group", { name: "Hephaestus" });
		const content = within(bubble).getByText(MENTOR_LINE);
		const style = getComputedStyle(content);
		await expect(bubble).toHaveAttribute("data-variant", "speech");
		await expect(style.borderTopWidth).toBe("2px");
		await expect(style.borderTopColor).toBe(themeColor(content, "foreground", "border-top-color"));
		await expect(style.boxShadow).toContain(themeColor(content, "brand", "color"));
		await expect(contrastRatio(style.color, style.backgroundColor)).toBeGreaterThanOrEqual(4.5);
		await expect(Number.parseFloat(style.borderBottomLeftRadius)).toBeLessThan(
			Number.parseFloat(style.borderBottomRightRadius),
		);
	},
});

export const SpeechDark = meta.story({ ...Speech.input, globals: { theme: "dark" } });
