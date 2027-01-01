import { cn } from "cn";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { GitHubDiff } from "@/integrations/github/components/Diff";
import { NativeEvidence } from "@/integrations/github/components/Preview";
import { referenceExample } from "@/integrations/github/components/reference-fixtures";
import {
	diff,
	log,
	previewData,
	thread,
	reviewer,
} from "@/integrations/github/foundations/fixtures";
import { Sample } from "@/integrations/github/foundations/Samples";
import { ItemReference } from "@/integrations/items/ItemReference";
import { expectNoPageOverflow } from "@/stories/reflow";
import s from "@/integrations/github/foundations/Primer.module.css";

const cited = referenceExample("evidence").to;
const removed = typeof cited === "object" ? { ...cited, availability: "REMOVED" } : cited;

/** Read the lines, comment or log that support a review. */
const meta = preview.meta({
	component: ItemReference,
	args: referenceExample("evidence"),
	argTypes: { level: { control: false } },
	parameters: { layout: "padded" },
	render: (args) => (
		<div className="mx-auto max-w-2xl min-w-0 text-sm wrap-anywhere">
			<ItemReference {...args} />
		</div>
	),
});
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("src/route.ts")).toBeVisible();
		await expect(canvas.getByText(/const stops = route.stops/u)).toBeVisible();
	},
});
export const Light = meta.story({ globals: { theme: "light" } });
export const Dark = meta.story({ globals: { theme: "dark" } });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
/** The pull request is gone from GitHub. One sentence stands in place of the lines. */
export const Removed = meta.story({
	args: { to: removed },
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Excerpt unavailable")).toBeVisible();
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});
/** The reader may not open the cited work. One sentence stands in its place, and it names no work. */
export const NotOpenToTheReader = meta.story({
	args: { to: { availability: "UNAVAILABLE" }, facts: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Work unavailable")).toBeVisible();
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});
export const Patch = meta.story({ render: () => <Sample ids={[242]} /> });
export const Comment = meta.story({ render: () => <Sample ids={[243]} /> });
export const Log = meta.story({ render: () => <Sample ids={[244]} /> });
export const NoDescription = meta.story({ render: () => <Sample ids={[245]} /> });
export const Compact = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[242]} register="compact" />,
});
export const SelectedOldAndNewLines = meta.story({
	render: () => (
		<div className={cn(s.base, s.stack)}>
			<GitHubDiff diff={{ ...diff, selection: { side: "OLD", startLine: 42, endLine: 42 } }} />
			<GitHubDiff diff={{ ...diff, selection: { side: "NEW", startLine: 41, endLine: 42 } }} />
		</div>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText("Selected original line")).toHaveLength(1);
		await expect(canvas.getAllByText("Selected new line")).toHaveLength(2);
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});
/** A path that is wider than its column wraps after a slash. The file name keeps its line number. */
export const PathInANarrowColumn = meta.story({
	render: () => (
		<div className={cn(s.base, "w-72")}>
			<GitHubDiff
				diff={{
					...diff,
					location: "packages/timetable/src/overnight.ts:43",
					url: "https://github.com/harbor/timetable/pull/93/files",
				}}
			/>
		</div>
	),
	play: async ({ canvas }) => {
		const fileName = canvas.getByText(/overnight\.ts:43$/u).lastChild;
		if (!fileName) {
			throw new Error("The path has no file name.");
		}
		const range = document.createRange();
		range.selectNodeContents(fileName.parentElement ?? fileName);
		await expect(range.getClientRects().length).toBeGreaterThan(1);
		range.selectNodeContents(fileName);
		await expect(fileName.textContent).toBe("overnight.ts:43");
		await expect(range.getClientRects()).toHaveLength(1);
	},
});
export const DiffWithoutHeader = meta.story({
	render: () => (
		<NativeEvidence
			to={previewData.to}
			facts={{
				evidence: {
					kind: "diff",
					text: " const start = 3\n-if (hour <= start)\n+if (hour < start)",
				},
			}}
		/>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("const start = 3")).toBeVisible();
		await expect(canvas.queryByText("1")).toBeNull();
		await expect(canvas.queryByText("2")).toBeNull();
	},
});

const verifiedRange = { side: "NEW", startLine: 42, endLine: 42 } as const;
const changedComparison = {
	author: reviewer,
	body: [
		"Check the boundary.",
		"```suggestion",
		thread.suggestion.after,
		"```",
		"The change keeps the first sailing on Tuesday.",
	].join("\n"),
	suggestion: thread.suggestion.after,
};
export const InlineSuggestion = meta.story({
	render: () => (
		<GitHubDiff diff={{ ...diff, selection: verifiedRange }} review={changedComparison} />
	),
	play: async ({ canvas }) => {
		const change = canvas.getByText(thread.suggestion.after.trim());
		await expect(change).toBeVisible();
		await expect(canvas.getByText("Check the boundary.")).toBeVisible();
		await expect(canvas.getByText("The change keeps the first sailing on Tuesday.")).toBeVisible();
		await expect(canvas.queryByText(/```suggestion/u)).toBeNull();
		await expect(change.compareDocumentPosition(canvas.getByText(/return departuresFor/u))).toBe(
			Node.DOCUMENT_POSITION_FOLLOWING,
		);
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});
export const SuggestionWithoutSelection = meta.story({
	render: () => <GitHubDiff diff={{ text: " const first = 3" }} review={changedComparison} />,
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Check the boundary.")).toBeVisible();
		await expect(canvas.getByText(thread.suggestion.after.trim())).toBeVisible();
		await expect(canvas.getByText(/No line range/u)).toBeVisible();
		await expect(canvas.queryByText("42")).toBeNull();
	},
});
export const MissingStartLine = meta.story({
	render: () => (
		<GitHubDiff
			layout="split"
			diff={{ ...diff, selection: { ...verifiedRange, startLine: 39 } }}
			review={changedComparison}
		/>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/no matching line range/u)).toBeVisible();
		await expect(canvas.queryByText("Selected new line")).toBeNull();
		await expect(canvas.getByText("Check the boundary.")).toBeVisible();
		await expect(canvas.getByText(thread.suggestion.after.trim())).toBeVisible();
	},
});
export const DifferentFile = meta.story({
	render: () => <GitHubDiff diff={{ ...diff, location: "src/today.ts", thread }} />,
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/does not match this excerpt/u)).toBeVisible();
		await expect(canvas.getByText(thread.location)).toBeVisible();
		await expect(canvas.getByText(thread.comments[0].body)).toBeVisible();
		await expect(
			canvas
				.getByText(/return departuresFor/u)
				.compareDocumentPosition(canvas.getByText("Suggested change")),
		).toBe(Node.DOCUMENT_POSITION_FOLLOWING);
	},
});
export const CommentOnThePatch = meta.story({
	render: () => (
		<NativeEvidence
			to={previewData.to}
			facts={{
				people: previewData.facts.people.map(({ person }) => ({
					person: { ...person, nativeLabel: reviewer.login },
					role: { code: "COMMENT_AUTHOR", name: "Comment author" },
				})),
				evidence: {
					kind: "comment",
					text: thread.comments[0].body,
					location: diff.location,
					quote: "When does the new day start?",
					replies: { count: 1 },
					diff: { text: diff.text, location: diff.location, selection: verifiedRange },
				},
			}}
		/>
	),
	play: async ({ canvas }) => {
		const comment = canvas.getByText(thread.comments[0].body);
		await expect(comment).toBeVisible();
		await expect(comment.compareDocumentPosition(canvas.getByText(/return departuresFor/u))).toBe(
			Node.DOCUMENT_POSITION_FOLLOWING,
		);
		await expect(canvas.getByText(reviewer.login)).toBeVisible();
		await expect(canvas.getByText("When does the new day start?")).toBeVisible();
		await expect(canvas.getByText("1 reply")).toBeVisible();
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});
export const MissingCommentAuthor = meta.story({
	render: () => (
		<NativeEvidence
			to={previewData.to}
			facts={{
				people: previewData.facts.people,
				evidence: {
					kind: "comment",
					text: thread.comments[0].body,
					location: "src/departure.ts",
					diff: { text: diff.text, location: diff.location, selection: verifiedRange },
				},
			}}
		/>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/different locations/u)).toBeVisible();
		await expect(canvas.getByText("Author")).toBeVisible();
		await expect(canvas.queryByText(/commented/u)).toBeNull();
		await expect(canvas.getByText(thread.comments[0].body)).toBeVisible();
	},
});

export const CommentAsText = meta.story({
	render: () => (
		<NativeEvidence
			to={previewData.to}
			facts={{ evidence: { kind: "comment", text: "Keep <time>03:00</time> on the new day." } }}
		/>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Keep <time>03:00</time> on the new day.")).toBeVisible();
	},
});

export const LogExcerpt = meta.story({
	render: () => (
		<NativeEvidence
			to={previewData.to}
			facts={{ evidence: { kind: "log", location: log.location, text: log.text } }}
		/>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Expected: Tuesday")).toBeVisible();
		await expect(canvas.queryByText("73")).toBeNull();
	},
});
