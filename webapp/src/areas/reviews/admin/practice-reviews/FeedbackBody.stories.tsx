import { expect, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { ModelLinkHostsContext } from "@/components/patterns/content/model-links";
import { WRITTEN_BY_HEPHAESTUS } from "@/components/practice-vocabulary/WrittenByHephaestusNote";

import { feedbackMarkdownLoader } from "./feedback-markdown-loader";
import { FeedbackBody } from "./FeedbackBody";

const body =
	"## What worked\n\nThe controller stays focused on HTTP concerns.\n\n[Read the guide](https://example.com/guide).";

const meta = preview.meta({
	component: FeedbackBody,
	loaders: [feedbackMarkdownLoader],
	parameters: { layout: "padded", chromatic: { viewports: [320, 768] } },
	// A workspace page lists the hosts that its model-written links may reach; here, the example host.
	decorators: [
		(Story) => (
			<ModelLinkHostsContext value={["example.com"]}>
				<Story />
			</ModelLinkHostsContext>
		),
	],
	args: {
		feedback: { body, destination: "ON_WORK", textHidden: false },
	},
});

/**
 * The ordinary case wears no badge: text that reached the developer needs no marking, and the page
 * this card sits on says so once already. The header row is then the view switch alone, sitting on
 * the same left edge as the note below it.
 */
export const OnTheWork = meta.story({
	play: async ({ canvas }) => {
		// The renderer loads on first use, so the Markdown arrives after the card.
		await canvas.findByRole("heading", { level: 4, name: "What worked" });
		await expect(canvas.queryByText("Delivered")).not.toBeInTheDocument();
		canvas.getByRole("tablist", { name: "How to show the feedback" });
		await expect(canvas.getByText(WRITTEN_BY_HEPHAESTUS)).toBeVisible();
	},
});

/**
 * Switching views, and the wiring a screen reader needs to follow it: the two views are named, the
 * one being shown says so in `aria-selected` rather than only in colour, and the body announces the
 * view it belongs to.
 */
export const SwitchToSource = meta.story({
	play: async ({ canvas, userEvent }) => {
		await canvas.findByRole("heading", { level: 4, name: "What worked" });
		const views = within(canvas.getByRole("tablist", { name: "How to show the feedback" }));
		const rendered = views.getByRole("tab", { name: "Rendered" });
		const source = views.getByRole("tab", { name: "Source" });
		await expect(rendered).toHaveAttribute("aria-selected", "true");
		await expect(source).toHaveAttribute("aria-selected", "false");
		// The body is the tab's panel, not a sibling div that happens to sit under it.
		await expect(canvas.getByRole("tabpanel", { name: "Rendered" })).toHaveAttribute(
			"id",
			rendered.getAttribute("aria-controls"),
		);

		await userEvent.click(source);
		await expect(canvas.getByRole("tabpanel", { name: "Source" }).textContent).toContain(
			"## What worked",
		);
		await expect(canvas.getByRole("button", { name: "Copy source" })).toBeEnabled();
		await expect(source).toHaveAttribute("aria-selected", "true");
		await expect(rendered).toHaveAttribute("aria-selected", "false");
		// The view left behind goes: one panel, and no heading from the Markdown it was showing.
		// Awaited because the primitive keeps the closing panel until its transition finishes.
		await waitFor(async () => {
			await expect(canvas.queryByRole("heading", { level: 4 })).not.toBeInTheDocument();
			await expect(canvas.getAllByRole("tabpanel")).toHaveLength(1);
		});

		// The arrow keys walk the views and Enter opens one, which is what a tab list promises a
		// keyboard user; switching back is never a state in which the body shows nothing.
		await userEvent.keyboard("{ArrowLeft}{Enter}");
		await canvas.findByRole("heading", { level: 4, name: "What worked" });
		await expect(rendered).toHaveAttribute("aria-selected", "true");
	},
});

// Source denial withholds private prose even when the caller supplies it.
export const ForConversation = meta.story({
	args: { feedback: { body, destination: "CONVERSATION", textHidden: true } },
	play: async ({ canvas }) => {
		canvas.getByText(/withheld from admins/u);
		await expect(canvas.queryByText("What worked")).toBeNull();
		await expect(canvas.queryByText(/No feedback text is recorded/u)).toBeNull();
	},
});

export const ForPracticePage = meta.story({
	args: { feedback: { body, destination: "PRACTICE_PAGE", textHidden: true } },
	play: async ({ canvas }) => {
		canvas.getByText(/written for the developer’s own practice pages/u);
		await expect(canvas.queryByText("What worked")).toBeNull();
	},
});

export const NoRecordedText = meta.story({
	args: {
		feedback: { body: null, destination: "ON_WORK", textHidden: false },
	},
	play: async ({ canvas }) => {
		canvas.getByText("No feedback text is recorded here.");
		await expect(canvas.queryByText(WRITTEN_BY_HEPHAESTUS)).toBeNull();
	},
});

const UUID = "0b7d3c2e-8f14-4a6b-9c5d-2e1f0a3b4c5d";
const marker = `<!-- hephaestus:practice-review:${UUID} -->`;
const disclosure =
	"<sub>Practice review &middot; Model. This feedback is AI-generated and can be inaccurate. Answer or disagree in [Hephaestus](https://example.com/respond).</sub>";
const settings = "<sub>[Why you see this and how to stop it](https://example.com/settings)</sub>";
const postedBody = [
	marker,
	`The controller stays focused on HTTP concerns.\n\n\`\`\`md\n${marker}\n${disclosure}\n\`\`\``,
	"<details>kept as written</details>",
	"---",
	`${disclosure}\n${settings}\n`,
].join("\n\n");

/**
 * A body as Hephaestus posted it on the work: the comment it finds its copy by is left out of the
 * rendered view and the footer reads as words and links, while the source shows the stored text
 * exactly and a code block quoting either keeps it.
 */
export const AsPostedOnTheWork = meta.story({
	args: { feedback: { body: postedBody, destination: "ON_WORK", textHidden: false } },
	play: async ({ canvas, userEvent }) => {
		const rendered = canvas.getByRole("tabpanel", { name: "Rendered" });
		await expect(
			await within(rendered).findByRole("link", { name: "Hephaestus (opens in a new tab)" }),
		).toHaveAttribute("href", "https://example.com/respond");
		within(rendered).getByRole("link", {
			name: "Why you see this and how to stop it (opens in a new tab)",
		});
		await expect(rendered.textContent).toContain("Practice review · Model.");
		// Only the quote in the code block still carries the comment and the tags.
		await expect(rendered.textContent.split(UUID)).toHaveLength(2);
		await expect(rendered.textContent.split("<sub>")).toHaveLength(2);
		await expect(rendered.textContent).toContain("<details>");

		await userEvent.click(canvas.getByRole("tab", { name: "Source" }));
		await expect(canvas.getByRole("tabpanel", { name: "Source" }).textContent).toBe(postedBody);
	},
});

/**
 * A composed body is model output that quotes a developer's own text, so it is rendered as untrusted
 * Markdown: images are dropped entirely and only `http(s)` links stay links.
 */
export const UntrustedMarkdown = meta.story({
	args: {
		feedback: {
			body: [
				"![tracking pixel](https://attacker.example/pixel.png)",
				"[unsafe link](javascript:alert(1))",
				"<img src=x onerror=alert(1)>",
				"[safe link](https://example.com/docs)",
				"[outside link](https://attacker.example/?q=context)",
			].join("\n\n"),
			destination: "ON_WORK",
			textHidden: false,
		},
	},
	play: async ({ canvas, canvasElement }) => {
		await canvas.findByText("unsafe link");
		await expect(canvasElement.querySelector("img")).toBeNull();
		await expect(canvas.queryByRole("link", { name: "unsafe link" })).not.toBeInTheDocument();
		await expect(
			canvas.getByRole("link", { name: "safe link (opens in a new tab)" }),
		).toHaveAttribute("href", "https://example.com/docs");
		// A host outside the workspace shows the address as code, never as a link.
		await expect(canvas.queryByRole("link", { name: /outside link/u })).not.toBeInTheDocument();
		canvas.getByText("https://attacker.example/?q=context");
	},
});

export const HiddenSource = meta.story({
	args: { feedback: { body, destination: "ON_WORK", textHidden: true } },
	play: async ({ canvas }) => {
		canvas.getByText(
			"Feedback text is hidden because access to its sources could not be verified.",
		);
		await expect(canvas.queryByText("What worked")).toBeNull();
		await expect(canvas.queryByText(/No feedback text is recorded/u)).toBeNull();
	},
});
