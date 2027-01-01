import { expect, fn, waitFor } from "storybook/test";
import preview from "#.storybook/preview";
import { WorkWorkspace } from "@/components/patterns/details/WorkLink";
import { ItemArrival } from "@/integrations/items/ArrivalTarget";
import {
	WorkComparison,
	type ComparisonProps,
	type ComparisonState,
} from "@/integrations/items/WorkComparison";
import { exampleReference } from "@/stories/integrations/test-data";
import { expectNoPageOverflow } from "@/stories/reflow";
import { daysBefore } from "@/stories/story-clock";
import { documentDetail, documentOrigin } from "./work-fixtures";
import { WorkContent, DocumentRevisions } from "./WorkContent";

const author = exampleReference({
	provider: "OUTLINE",
	kind: "person",
	id: "14",
	title: "Lena Ortiz",
	url: "https://notes.example.org/people/lena",
});
const publishedAt = daysBefore(3);
const text = `Keep the same scale when a reader filters the chart. If the scale changes, a quiet day can look as busy as the release.

Use the busiest day in the full date range to set the top of the axis. When someone hides a series, leave the tick marks where they are.

Check the result with a week that includes a release. Hide the release series, then show it again. The other bars should stay the same height.`;

const empty = { comments: [], revisions: [], history: [] };
const guide = documentDetail.text ?? "";
const meta = preview.meta({
	component: WorkContent,
	render: (args) => (
		<div className={args.level === 3 ? "mx-auto max-w-xl" : "mx-auto max-w-3xl"}>
			<WorkContent {...args} />
		</div>
	),
	args: {
		origin: author.origin,

		level: 2,
		detail: { ...empty, author, publishedAt, text },
	},
});

/** The whole document as Outline sets it, then every comment with a face, a name and its age. */
export const Complete = meta.story({
	args: { origin: documentOrigin, detail: documentDetail },
	play: async ({ canvas }) => {
		await expect(
			canvas.findByRole("heading", { name: "What the rider sees", level: 3 }),
		).resolves.toBeVisible();
		await expect(
			canvas.getByRole("heading", { name: "When every stop is closed", level: 3 }),
		).toBeVisible();
		await expect(canvas.getAllByRole("list")).toHaveLength(2);
		// Jean Park wrote one comment and resolved the thread.
		await expect(canvas.getAllByText("Jean Park")).toHaveLength(2);
		await expect(canvas.getAllByText("Lena Ortiz")).toHaveLength(2);
		await expect(canvas.getByText("Tomás Reyes")).toBeVisible();
		const sent = canvas.getByText("4 days ago");
		// The exact time is on hover, to the minute.
		await expect(sent.title).toMatch(/^\d{1,2} \w+ \d{4}, \d{1,2}:\d{2} [ap]m$/u);
		await expect(canvas.getByText(/Resolved by/u)).toHaveTextContent(
			"Resolved by Jean Park · 2 days ago",
		);
		await expect(canvas.queryByText("Unknown account")).toBeNull();
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		const paragraph = await canvas.findByText(/Keep the same scale/u);
		await expect(paragraph.closest("[data-agent-hidden]")).not.toBeNull();
		// The facts beside the text name the author and the date.
		await expect(canvas.queryByText("Lena Ortiz")).toBeNull();
		await expect(canvas.queryByRole("time")).toBeNull();
	},
});

export const Drawer = meta.story({
	args: { level: 3, detail: { ...empty, author, publishedAt, text } },
	globals: { theme: "dark" },
});

export const TextOnly = meta.story({
	args: {
		detail: {
			...empty,
			text: '# Test the chart\n\nKeep `<img src="/chart.svg">` inside the example.\n\n![Chart](https://example.invalid/chart.png)\n\n[View chart](/chart)',
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.findByRole("heading", { name: "Test the chart", level: 3 }),
		).resolves.toBeVisible();
		await expect(canvas.getByText(/<img src=/u)).toBeVisible();
		await expect(canvas.queryByRole("img")).toBeNull();
		await expect(canvas.queryByRole("link")).toBeNull();
		await expect(canvas.queryByRole("time")).toBeNull();
	},
});

export const Empty = meta.story({
	args: { detail: { ...empty, author, publishedAt, text: "" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This document is empty.")).toBeVisible();
	},
});

export const TextUnavailable = meta.story({
	args: { detail: { ...empty, author, publishedAt } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Document text is unavailable.")).toBeVisible();
	},
});

export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	args: {
		origin: documentOrigin,
		detail: {
			...documentDetail,
			text: `${guide}\n\nSee \`route_keeps_its_shape_when_a_closed_stop_is_skipped_and_named_in_the_first_step\`.`,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.findByText(/route_keeps_its_shape/u)).resolves.toBeVisible();
		await expect(canvas.getByText("Tomás Reyes")).toBeVisible();
		await expectNoPageOverflow();
	},
});

const editor = exampleReference({
	provider: "OUTLINE",
	kind: "person",
	id: "27",
	title: "Jean Park",
	url: "https://notes.example.org/people/jean",
});
const from = "759c676f-5773-42f3-aa70-5579e23a03ad";
const to = "f9a61ce3-96d2-48ab-84ed-20edcd39bfa3";
const history = {
	history: [],
	author,
	publishedAt,
	text,
	comments: [
		{
			id: "2",
			parent: "1",
			author: editor,
			createdAt: daysBefore(1),
			updatedAt: daysBefore(1),
			body: "I added the keyboard check.",
		},
		{
			id: "1",
			author,
			createdAt: daysBefore(2),
			updatedAt: daysBefore(1),
			body: "Can we test this with the keyboard?",
			anchor: "Hide the release series",
			resolvedAt: daysBefore(0),
			resolver: editor,
		},
		{
			id: "3",
			author: { ...editor, origin: { ...editor.origin, sourceKey: "another-source" } },
			createdAt: publishedAt,
			updatedAt: publishedAt,
			body: "Other workspace",
		},
	],
	revisions: [
		{ id: to, createdAt: daysBefore(1), author: editor },
		{ id: from, createdAt: daysBefore(2), author },
	],
};

function withComparison(result: ComparisonState) {
	return function Comparison({
		workspaceSlug,
		itemId,
		from: before,
		to: after,
		children,
	}: ComparisonProps) {
		if (workspaceSlug !== "atlas" || itemId !== "481" || before !== from || after !== to) {
			throw new Error("The comparison must use the two revisions in chronological order.");
		}
		return children(result);
	};
}
const ready = withComparison({
	status: "ready",
	before: "Use the current scale.",
	after: "Keep the scale fixed.",
});
const retryComparison = fn();
const unavailable = withComparison({
	status: "unavailable",
	onRetry: retryComparison,
	pending: false,
});
const loading = withComparison({ status: "loading" });
const failed = withComparison({
	status: "error",
	error: { status: 503 },
	onRetry: fn(),
	pending: false,
});

/** A comment can carry a bare account. It takes the name that the same account has elsewhere on the page. */
export const CommentAttribution = meta.story({
	args: {
		detail: {
			...empty,
			author,
			comments: [author, editor].map(({ id, origin, kind, noun, availability }) => ({
				id,
				author: { id, origin, kind, noun, availability },
				createdAt: publishedAt,
				updatedAt: publishedAt,
				body: id === author.id ? "I changed the scale." : "Can I try the new filter?",
			})),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Lena Ortiz")).toBeVisible();
		await expect(canvas.getByText("Unknown account")).toBeVisible();
		await expect(canvas.queryByText("Person")).toBeNull();
		await expect(canvas.getByText("Can I try the new filter?")).toBeVisible();
		await expect(canvas.getAllByRole("time")).toHaveLength(2);
	},
});

/** The comment stays. The account that wrote it no longer has a name or a face. */
export const RemovedCommenter = meta.story({
	args: {
		detail: {
			...empty,
			text,
			comments: [
				{
					id: "1",
					author: { ...editor, availability: "REMOVED", title: "Jean Park" },
					createdAt: publishedAt,
					updatedAt: publishedAt,
					body: "Can I try the new filter?",
				},
			],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Removed account")).toBeVisible();
		await expect(canvas.queryByText("Jean Park")).toBeNull();
		await expect(canvas.getByText("Can I try the new filter?")).toBeVisible();
	},
});

export const CommentsWithoutText = meta.story({
	args: { detail: { ...empty, author, publishedAt, comments: history.comments } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Document text is unavailable.")).toBeVisible();
		await expect(canvas.getByText("I added the keyboard check.")).toBeVisible();
	},
});

export const Discussion = meta.story({
	args: { detail: history },
	render: (args) => (
		<WorkWorkspace value="atlas">
			<WorkComparison value={ready}>
				<WorkContent {...args} />
				<DocumentRevisions revisions={args.detail.revisions} itemId="481" level={args.level} />
			</WorkComparison>
		</WorkWorkspace>
	),
	play: async ({ canvas, userEvent }) => {
		await expect(await canvas.findByText(/Keep the same scale/u)).toBeVisible();
		const first = canvas.getByText("Can we test this with the keyboard?");
		const reply = canvas.getByText("I added the keyboard check.");
		await expect(first.compareDocumentPosition(reply)).toBe(Node.DOCUMENT_POSITION_FOLLOWING);
		await expect(canvas.getByText("Hide the release series")).toBeVisible();
		await expect(canvas.getByText(/Resolved by/u)).toHaveTextContent(/Resolved by Jean Park/u);
		await expect(canvas.queryByText("Other workspace")).toBeNull();
		await expect(canvas.queryByText("Keep the scale fixed.")).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Compare with previous" }));
		await expect(await canvas.findByText("Use the current scale.")).toBeVisible();
		await expect(canvas.getByText("Keep the scale fixed.")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Hide comparison" }));
		await waitFor(async () => expect(canvas.queryByText("Keep the scale fixed.")).toBeNull());
	},
});

export const ComparisonUnavailable = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	args: { detail: history },
	render: (args) => (
		<WorkWorkspace value="atlas">
			<WorkComparison value={unavailable}>
				<WorkContent {...args} />
				<DocumentRevisions revisions={args.detail.revisions} itemId="481" level={args.level} />
			</WorkComparison>
		</WorkWorkspace>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Compare with previous" }));
		await expect(canvas.getByText("We could not compare these revisions")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(retryComparison).toHaveBeenCalled();
		await expect(canvas.getByRole("heading", { name: "Revision history" })).toBeVisible();
		await expect(await canvas.findByText(/Keep the same scale/u)).toBeVisible();
		await expectNoPageOverflow();
	},
});
export const ComparisonLoading = meta.story({
	args: { detail: history },
	render: (args) => (
		<WorkWorkspace value="atlas">
			<WorkComparison value={loading}>
				<WorkContent {...args} />
				<DocumentRevisions revisions={args.detail.revisions} itemId="481" level={args.level} />
			</WorkComparison>
		</WorkWorkspace>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Compare with previous" }));
		await expect(canvas.getByText("Loading comparison…")).toBeVisible();
	},
});
export const ComparisonError = meta.story({
	args: { detail: history },
	render: (args) => (
		<WorkWorkspace value="atlas">
			<WorkComparison value={failed}>
				<WorkContent {...args} />
				<DocumentRevisions revisions={args.detail.revisions} itemId="481" level={args.level} />
			</WorkComparison>
		</WorkWorkspace>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Compare with previous" }));
		await expect(canvas.getByText("We could not load the comparison")).toBeVisible();
	},
});

/** A link to a heading arrives at the heading with the text under it, up to the next heading of its rank. */
export const ArrivesAtPassage = meta.story({
	args: { origin: documentOrigin, detail: documentDetail },
	render: (args) => (
		<ItemArrival value={{ part: "PASSAGE", id: "what-the-directions-do" }}>
			<WorkContent {...args} />
		</ItemArrival>
	),
	play: async ({ canvas }) => {
		const heading = await canvas.findByRole("heading", { name: "What the directions do" });
		const arrived = heading.closest(".relative");
		await expect(arrived).toContainElement(canvas.getByText(/Join the stop before it/u));
		await expect(arrived).toContainElement(
			canvas.getByRole("heading", { name: "When every stop is closed" }),
		);
		await expect(arrived).not.toContainElement(
			canvas.getByRole("heading", { name: "Check your change" }),
		);
		await expect(
			canvas.getByRole("heading", { name: "What the rider sees" }).closest(".relative"),
		).toBeNull();
	},
});
