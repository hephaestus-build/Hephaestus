import { ArrowUpRightIcon, GitCommitHorizontalIcon } from "lucide-react";
import { expect, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { ScrollArea, ScrollBar } from "@/components/ui/scroll-area";
import { expectNoPageOverflow } from "@/stories/reflow";

const commits = [
	["31ec898", "Add an example to the guide"],
	["b5a0342", "Keep focus on the selected file"],
	["250ba73", "Cover an empty file list"],
	["51da067", "Make the file name wrap"],
	["4cb327a", "Restore the last selection"],
	["6f28add", "Update the screenshots"],
] as const;

const meta = preview.meta({
	component: ScrollArea,
	subcomponents: { ScrollBar },
	argTypes: {
		type: { control: "inline-radio", options: ["auto", "always", "hover", "scroll"] },
		viewportClassName: {
			control: {
				type: "inline-radio",
				labels: { "max-h-32": "8rem", "max-h-48": "12rem", "max-h-96": "24rem" },
			},
			options: ["max-h-32", "max-h-48", "max-h-96"],
		},
	},
	parameters: { layout: "padded" },
	args: { type: "auto", viewportClassName: "max-h-48" },
	render: (args) => (
		<section className="mx-auto max-w-sm rounded-xl border bg-card text-sm">
			<h2 className="flex items-center gap-2 border-b px-4 py-3 font-medium">
				<GitCommitHorizontalIcon aria-hidden className="size-4 text-muted-foreground" />
				Commits
				<span className="ms-auto text-xs text-muted-foreground">{commits.length}</span>
			</h2>
			<ScrollArea {...args} role="region" aria-label="Commit history">
				<ol className="divide-y px-4">
					{commits.map(([id, summary]) => (
						<li key={id} className="flex items-baseline justify-between gap-3 py-3">
							{summary}
							<code className="text-xs text-muted-foreground">{id}</code>
						</li>
					))}
				</ol>
			</ScrollArea>
		</section>
	),
});

/** A keyboard reader can scroll the history when it has no links or buttons. */
export const Overflowing = meta.story({
	play: async ({ canvas }) => {
		const history = canvas.getByRole("region", { name: "Commit history" });
		await waitFor(async () => expect(history).toHaveAttribute("data-overflow-y"));
		const bar = history.querySelector(
			"[data-slot=scroll-area-scrollbar][data-orientation=vertical]",
		);
		await expect(bar).toHaveAttribute("data-visible");
		await expect(history.querySelector("[data-slot=scroll-area-viewport]")).toHaveAttribute(
			"tabindex",
			"0",
		);
		await expectNoPageOverflow();
	},
});

/** A list that fits needs neither a thumb nor a tab stop. */
export const Fits = meta.story({
	args: { viewportClassName: "max-h-96" },
	play: async ({ canvas }) => {
		const history = canvas.getByRole("region", { name: "Commit history" });
		await expect(history).not.toHaveAttribute("data-overflow-y");
		const viewport = history.querySelector<HTMLElement>("[data-slot=scroll-area-viewport]");
		await expect(viewport?.tabIndex).toBe(-1);
		await expect(
			history.querySelector("[data-slot=scroll-area-scrollbar][data-visible]"),
		).toBeNull();
	},
});

/** Tab moves directly to the link and scrolls the whole focus ring into view. */
export const LinkBelowTheFold = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: { type: "hover" },
	render: (args) => (
		<div className="mx-auto max-w-sm rounded-xl border bg-card text-sm">
			<ScrollArea {...args}>
				<ol className="space-y-4 p-4 leading-relaxed">
					<li>Keep each action close to the work it changes.</li>
					<li>Give the main action a solid fill and use a quiet color for nearby actions.</li>
					<li>Keep focus visible when menus and dialogs close.</li>
					<li>Check the page with a keyboard and a narrow window.</li>
					<li>
						<a
							href="./?path=/docs/design-system-foundations--docs"
							target="_top"
							className="inline-flex items-center gap-1 rounded-sm font-medium hover:text-highlight focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-ring"
						>
							Design system foundations <ArrowUpRightIcon aria-hidden className="size-4" />
						</a>
					</li>
				</ol>
			</ScrollArea>
		</div>
	),
	play: async ({ canvas, userEvent }) => {
		const link = canvas.getByRole("link", { name: "Design system foundations" });
		const viewport = link.closest("[data-slot=scroll-area-viewport]");
		await waitFor(async () => expect(viewport).toHaveAttribute("data-overflow-y"));
		const topBeforeFocus = link.getBoundingClientRect().top;
		await userEvent.tab();
		await expect(link).toHaveFocus();
		await expect(link.getBoundingClientRect().top).toBeLessThan(topBeforeFocus);
		await expect(viewport?.getBoundingClientRect().bottom).toBeGreaterThanOrEqual(
			link.getBoundingClientRect().bottom + 4,
		);
		await expectNoPageOverflow();
	},
});

export const DarkMode = meta.story({
	play: async ({ canvas, userEvent }) => {
		const history = canvas.getByRole("region", { name: "Commit history" });
		const viewport = history.querySelector("[data-slot=scroll-area-viewport]");
		await waitFor(async () => expect(viewport).toHaveAttribute("tabindex", "0"));
		await userEvent.tab();
		await expect(viewport).toHaveFocus();
	},
	globals: { theme: "dark", viewport: { value: "reflow" } },
});
