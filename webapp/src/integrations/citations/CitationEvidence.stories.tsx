import { expect, fn, spyOn, within } from "storybook/test";
import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";
import { CitationEvidence } from "./CitationEvidence";
import { board, discussion, messages, passage } from "./fixtures";
import { first } from "./reviewed-fixtures";

const fileUrl = "https://git.harbor.example/harbor/timetable/pull/93/files#diff-aa";
const lineUrl = "https://git.harbor.example/harbor/timetable/pull/93/files#diff-aaR43";
const structured = {
	url: fileUrl,
	...first,
	hunk: "",
	lines: [
		{ oldLine: 42, newLine: 42, text: "function discount(size) {" },
		{ oldLine: 43, text: "  return 10;" },
		{ newLine: 43, url: lineUrl, text: "  return size > 6 ? 10 : 0;" },
		{ oldLine: 44, newLine: 44, text: "}" },
	],
};
const citation = {
	sourceKind: "scm.pull-request.diff",
	hidden: null,
	sourcePath: null,
	path: first.path,
	startLine: first.startLine,
	endLine: first.endLine,
	side: first.side,
	commit: first.version,
	quote: "return size > 6 ? 10 : 0;",
	piece: null,
	verification: null,
};

/** The frame of the evidence and the tool's own view each load on demand. */
const LOADED = { timeout: 3000 };

const meta = preview.meta({
	component: CitationEvidence,
	args: {
		reference: first.source,
		citations: [{ ...citation, piece: structured }],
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
		const selected = await canvas.findByText("Selected new line", undefined, LOADED);
		await expect(selected.parentElement).toHaveTextContent("43");
		await expect(canvas.getByRole("link", { name: /^43\b/u })).toHaveAttribute("href", lineUrl);
		await expect(canvas.getByRole("link", { name: /^src\/fares.ts:43/u })).toHaveAttribute(
			"href",
			fileUrl,
		);
		const note = canvas.getByText(/Check the discount/u);
		await expect(note).toBeVisible();
		await expect(selected).toAppearBefore(note);
		for (const nextLine of canvas.getAllByText("44")) {
			await expect(note).toAppearBefore(nextLine);
		}
	},
});

export const GitLab = meta.story({
	args: {
		reference: discussion.source,
		citations: [
			{
				...citation,
				piece: {
					...structured,
					source: discussion.source,
					url: "https://forge.harbor.example/harbor/stations/-/merge_requests/28/diffs#file",
					lines: structured.lines.map((line) => ({
						...line,
						url:
							line.newLine === 43
								? "https://forge.harbor.example/harbor/stations/-/merge_requests/28/diffs#file_0_43"
								: undefined,
					})),
				},
			},
		],
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		const selected = await canvas.findByRole("img", { name: "New line 43" });
		await expect(selected).toHaveTextContent("+43");
		await expect(canvas.getByRole("link", { name: /^43\b/u })).toHaveAttribute(
			"href",
			"https://forge.harbor.example/harbor/stations/-/merge_requests/28/diffs#file_0_43",
		);
		const note = canvas.getByText(/Check the discount/u);
		await expect(note).toBeVisible();
		await expect(selected).toAppearBefore(note);
		for (const nextLine of canvas.getAllByText("44")) {
			await expect(note).toAppearBefore(nextLine);
		}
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
				hidden: null,
				path: null,
				side: null,
				quote: messages.turns[1]?.text ?? null,
				piece: messages,
			},
		],
		children: undefined,
	},
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Cited message", undefined, LOADED)).toBeVisible();
	},
});

export const Document = meta.story({
	args: {
		reference: passage.source,
		citations: [
			{
				...citation,
				sourceKind: "docs.document.core",
				hidden: null,
				path: null,
				side: null,
				quote: passage.quote,
				piece: passage,
			},
		],
		children: <p>The document specifies where to show the date.</p>,
	},
	play: async ({ canvas }) => {
		const marked = await canvas.findByText(passage.quote);
		await expect(marked.tagName).toBe("MARK");
		await expect(marked.closest("p")?.parentElement).toHaveTextContent(
			"The document specifies where to show the date.",
		);
	},
});

export const BoardSelection = meta.story({
	args: {
		reference: board.source,
		citations: [
			{
				...citation,
				sourceKind: "design.board",
				hidden: null,
				path: null,
				startLine: null,
				endLine: null,
				side: null,
				commit: null,
				quote: "Arrive 00:04 on Saturday",
				piece: board,
			},
		],
		children: <p>The arrival note includes the day.</p>,
	},
	play: async ({ canvas }) => {
		const selected = await canvas.findByText("Cited element");
		await expect(selected.closest("li")).toHaveTextContent("Arrive 00:04 on Saturday");
		await expect(selected.closest("li")).toHaveTextContent("The arrival note includes the day.");
	},
});

export const QuoteOnly = meta.story({
	args: { citations: [citation] },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("After")).toBeVisible();
		await expect(canvas.getByText("src/fares.ts:43")).toBeVisible();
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

const writeText = fn(async (_text: string) => {
	await Promise.resolve();
});

/** Keep a quoted message literal, even if it contains markup or a link. */
export const LongMessage = meta.story({
	args: {
		children: undefined,
		citations: [
			{
				...citation,
				sourceKind: "slack.conversation.thread",
				hidden: null,
				side: null,
				commit: `slack.thread:v1:${"d".repeat(64)}`,
				path: null,
				quote:
					"I’ll test the group fare by noon.\n<https://example.invalid/fares/acceptance/groups-of-six?branch=summer-timetable|Test plan>",
			},
		],
	},
	globals: { viewport: { value: "reflow" } },
	beforeEach: () => {
		const clipboard = spyOn(navigator.clipboard, "writeText").mockImplementation(writeText);
		return () => clipboard.mockRestore();
	},
	play: async ({ canvas, args, userEvent }) => {
		const message = canvas.getByRole("blockquote");
		await expect(message).toHaveAttribute("data-agent-hidden");
		await expect(message.textContent).toBe(args.citations[0]?.quote);
		await expect(canvas.queryByRole("link")).toBeNull();
		await expect(canvas.queryByText("Commit")).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Copy passage" }));
		await expect(writeText).toHaveBeenCalledWith(args.citations[0]?.quote);
		await expectNoPageOverflow();
	},
});

export const SeveralVersions = meta.story({
	args: {
		children: undefined,
		citations: [
			{ ...citation, side: "OLD", commit: "a".repeat(40), quote: "return 10;" },
			citation,
		],
	},
	beforeEach: () => {
		const clipboard = spyOn(navigator.clipboard, "writeText").mockImplementation(writeText);
		return () => clipboard.mockRestore();
	},
	play: async ({ canvas, userEvent }) => {
		const buttons = canvas.getAllByRole("button", { name: "Copy passage from fares.ts" });
		await expect(buttons).toHaveLength(2);
		const commits = canvas.getAllByRole("button", { name: "Copy cited commit hash" });
		await expect(commits).toHaveLength(2);
		for (const [index, commit] of commits.entries()) {
			const hash = index === 0 ? "a".repeat(40) : citation.commit;
			await expect(canvas.getByText(hash.slice(0, 7))).toBeVisible();
			await userEvent.click(commit);
			await expect(writeText).toHaveBeenLastCalledWith(hash);
		}
		for (const [index, button] of buttons.entries()) {
			await expect(canvas.getByText(index === 0 ? "Before" : "After")).toBeVisible();
			await userEvent.click(button);
			await expect(writeText).toHaveBeenLastCalledWith(index === 0 ? "return 10;" : citation.quote);
		}
	},
});
export const LongLines = meta.story({
	args: {
		citations: [
			{
				...citation,
				path: "server/src/main/java/de/tum/cit/aet/hephaestus/practices/result/PracticeResultRepository.java",
				quote:
					"SELECT r.review_id AS reviewId, MAX(r.recorded_at) AS reviewedAt FROM result r JOIN practice p ON p.id = r.practice_id JOIN practice_group g ON g.id = p.practice_group_id",
			},
		],
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, userEvent }) => {
		await expectNoPageOverflow();
		await userEvent.tab();
		await expect(
			canvas.getByRole("button", { name: "Copy passage from PracticeResultRepository.java" }),
		).toHaveFocus();
		await userEvent.tab();
		await expect(document.activeElement).toHaveTextContent("SELECT r.review_id");
	},
});

export const SeveralPlaces = meta.story({
	args: {
		citations: [
			{ ...citation, piece: structured },
			{
				...citation,
				startLine: 57,
				endLine: 57,
				quote: "return discount(6);",
				piece: {
					...structured,
					startLine: 57,
					endLine: 57,
					lines: [{ newLine: 57, text: "return discount(6);" }],
				},
			},
		],
	},
	play: async ({ canvas }) => {
		const file = within(canvas.getByRole("group", { name: "src/fares.ts" }));
		await expect(await file.findByText(/return discount\(6\)/u)).toBeVisible();
		await expect(file.getAllByText("Selected new line")).toHaveLength(2);
		await expect(file.getAllByText(/Check the discount/u)).toHaveLength(1);
	},
});

export const OriginalLines = meta.story({
	args: {
		citations: [
			{
				...citation,
				side: "OLD",
				quote: "return 10;",
				piece: {
					...structured,
					side: "OLD",
					url: undefined,
					lines: [
						{
							oldLine: 43,
							text: "  return 10;",
							url: "https://git.harbor.example/harbor/timetable/pull/93/files#diff-aaL43",
						},
						{ newLine: 43, text: "  return size > 6 ? 10 : 0;" },
					],
				},
			},
		],
	},
	play: async ({ canvas }) => {
		const old = await canvas.findByText("Selected original line");
		await expect(old.parentElement?.querySelector("a")).toHaveAttribute(
			"href",
			"https://git.harbor.example/harbor/timetable/pull/93/files#diff-aaL43",
		);
		await expect(canvas.queryByRole("link", { name: /^src\/fares.ts/u })).toBeNull();
	},
});
