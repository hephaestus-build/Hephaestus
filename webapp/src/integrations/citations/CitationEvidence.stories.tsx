import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";
import { CitationEvidence } from "./CitationEvidence";
import { discussion, messages, passage } from "./fixtures";
import { first } from "./reviewed-examples";

const citation = {
	sourceKind: "scm.pull-request.diff",
	sourcePath: null,
	path: first.path,
	startLine: first.startLine,
	endLine: first.endLine,
	side: first.side,
	commit: first.version,
	quote: "return size > 6 ? 10 : 0;",
	verification: null,
};

const meta = preview.meta({
	component: CitationEvidence,
	args: {
		reference: first.source,
		citations: [{ ...citation, piece: first }],
		children: <p>Check the discount when exactly six people travel.</p>,
	},
	render: (args) => (
		<div className="mx-auto max-w-xl">
			<CitationEvidence {...args} />
		</div>
	),
});

export const GitHub = meta.story({
	play: async ({ canvas }) => {
		const selected = await canvas.findByText("Selected new line");
		await expect(selected.parentElement).toHaveTextContent("43");
		await expect(canvas.getByText(/Check the discount/u)).toBeVisible();
	},
});

export const GitLab = meta.story({
	args: {
		reference: discussion.source,
		citations: [{ ...citation, piece: { ...first, source: discussion.source } }],
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("+43")).toBeVisible();
		await expect(canvas.getByText(/Check the discount/u)).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const Message = meta.story({
	args: {
		reference: messages.source,
		citations: [
			{
				...citation,
				sourceKind: "slack.conversation.thread",
				path: null,
				side: null,
				quote: messages.turns[1]?.text ?? null,
				piece: messages,
			},
		],
		children: undefined,
	},
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Cited message")).toBeVisible();
	},
});

export const Document = meta.story({
	args: {
		reference: passage.source,
		citations: [
			{
				...citation,
				sourceKind: "docs.document.core",
				path: null,
				side: null,
				quote: passage.quote,
				piece: passage,
			},
		],
		children: undefined,
	},
	play: async ({ canvas }) => {
		await expect((await canvas.findByText(passage.quote)).tagName).toBe("MARK");
	},
});

export const QuoteOnly = meta.story({
	args: { citations: [citation] },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("After")).toBeVisible();
		await expect(canvas.getByText("43")).toBeVisible();
		await expect(canvas.getByText(/return size/u).closest("[data-agent-hidden]")).not.toBeNull();
	},
});

export const Withheld = meta.story({
	args: { citations: [{ ...citation, quote: null }], children: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/passage was withheld/u)).toBeVisible();
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});
