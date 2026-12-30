import { expect, screen, within } from "storybook/test";
import preview from "#.storybook/preview";
import { expectSettledVisible } from "@/stories/overlay";
import { expectNoPageOverflow } from "@/stories/reflow";
import { RefGroup } from "./ItemReference";
import { articleRef, merge, people, pull, related } from "./token-examples";

const meta = preview.meta({
	component: RefGroup,
	parameters: { layout: "padded" },
	args: { items: related },
});

export const Default = meta.story();
export const ShortList = meta.story({
	args: { items: related, limit: 2, level: "number" },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("link", { name: /^web#18/u })).toHaveAttribute("href", pull.url);
		await userEvent.click(canvas.getByRole("button", { name: "2 more" }));
		const panel = await screen.findByRole("dialog", { name: "2 pull requests" });
		await expectSettledVisible(panel);
		await expect(within(panel).getAllByRole("listitem")).toHaveLength(2);
		await expect(panel).toHaveTextContent("Restore stops on sign-in");
	},
});

export const Counts = meta.story({
	args: { variant: "count", items: [pull, merge, articleRef] },
	play: async ({ canvas, userEvent }) => {
		const name = "1 document on Quillroom";
		const trigger = canvas.getByRole("button", { name });
		await userEvent.click(trigger);
		const panel = await screen.findByRole("dialog", { name });
		await expect(within(panel).getByRole("link")).toHaveAttribute("href", articleRef.url);
		await userEvent.keyboard("{Escape}");
		await expect(trigger).toHaveFocus();
	},
});
export const People = meta.story({
	args: { variant: "stack", items: people },
	play: async ({ canvas, userEvent }) => {
		const stack = canvas.getByRole("button", { name: /Ari Rowan @ari-r.*Ari Rowan @arowan/u });
		await expect(stack).toHaveTextContent(/^\+1$/u);
		await userEvent.click(stack);
		const panel = await screen.findByRole("dialog", { name: "5 people" });
		await expectSettledVisible(panel);
		await expect(within(panel).getAllByRole("listitem")).toHaveLength(5);
	},
});

export const AcrossKinds = meta.story({
	args: { items: [pull, merge, articleRef], level: "named" },
	globals: { viewport: { value: "reflow" } },
	play: async () => expectNoPageOverflow(),
});
export const Empty = meta.story({ args: { items: [] } });
