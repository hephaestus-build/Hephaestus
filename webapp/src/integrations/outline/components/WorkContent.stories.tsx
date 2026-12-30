import { expect, fn, waitFor } from "storybook/test";
import preview from "#.storybook/preview";
import { WorkWorkspace } from "@/components/patterns/details/WorkLink";
import {
	WorkComparison,
	type ComparisonProps,
	type ComparisonState,
} from "@/integrations/items/WorkComparison";
import { exampleReference } from "@/stories/integrations/test-data";
import { expectNoPageOverflow } from "@/stories/reflow";
import { daysBefore } from "@/stories/story-clock";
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

const empty = { comments: [], revisions: [] };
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

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /Lena Ortiz/u })).toHaveAttribute(
			"href",
			author.url,
		);
		await expect(canvas.getByText("Lena Ortiz").closest("[data-agent-hidden]")).not.toBeNull();
		const paragraph = await canvas.findByText(/Keep the same scale/u);
		await expect(paragraph.closest("[data-agent-hidden]")).not.toBeNull();
		await expect(canvas.getByRole("time")).toHaveAttribute("datetime", publishedAt.toISOString());
		await expect(canvas.queryByText(/Revision/u)).toBeNull();
	},
});

export const Drawer = meta.story({
	args: { level: 3, detail: { ...empty, author, publishedAt, revision: "18", text } },
	globals: { theme: "dark" },
});

export const PublicationOnly = meta.story({
	args: { detail: { ...empty, publishedAt, author: { ...author, availability: "REMOVED" } } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("Lena Ortiz")).toBeNull();
		await expect(canvas.getByRole("time")).toBeVisible();
	},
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
	args: { detail: { ...empty } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("heading")).toBeNull();
	},
});

export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	args: {
		detail: {
			...empty,
			author: { ...author, title: undefined, nativeLabel: "lena.ortiz" },
			text: "See `chart_axis_stays_fixed_when_the_release_series_is_hidden_and_restored`.",
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("lena.ortiz")).toBeVisible();
		await expect(canvas.findByText(/chart_axis_stays/u)).resolves.toBeVisible();
		await expectNoPageOverflow();
	},
});

const collection = exampleReference({
	provider: "OUTLINE",
	kind: "docs.collection",
	id: "charts",
	title: "Chart guidelines",
	url: "https://notes.example.org/collection/charts",
});
export const InCollection = meta.story({
	args: {
		place: collection,
		detail: {
			...empty,
			author,
			publishedAt,
			text,
			revision: "18",
			collectionIcon: "📊",
			collectionColor: "#0356D6",
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("📊")).toBeVisible();
		await expect(canvas.getByRole("link", { name: /Chart guidelines/u })).toHaveAttribute(
			"href",
			collection.url,
		);
		await expect(canvas.getByText("18")).toBeVisible();
	},
});
export const UnavailableCollection = meta.story({
	args: {
		place: { availability: "UNAVAILABLE" },
		detail: { ...empty, text, collectionIcon: "📊", collectionColor: "#0356D6" },
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("📊")).toBeNull();
		await expect(canvas.queryByRole("link")).toBeNull();
		await expect(canvas.findByText(/Keep the same scale/u)).resolves.toBeVisible();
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
const unavailable = withComparison({ status: "unavailable" });
const loading = withComparison({ status: "loading" });
const failed = withComparison({
	status: "error",
	error: { status: 503 },
	onRetry: fn(),
	pending: false,
});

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
		await expect(canvas.getAllByText("Lena Ortiz")).toHaveLength(2);
		await expect(canvas.queryByText("Person")).toBeNull();
		await expect(canvas.getByText("Can I try the new filter?")).toBeVisible();
		await expect(canvas.getAllByRole("time")).toHaveLength(2);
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
		await expect(canvas.getByText(/Resolved/u)).toBeVisible();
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
		await expect(canvas.getByText("This comparison is unavailable.")).toBeVisible();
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
