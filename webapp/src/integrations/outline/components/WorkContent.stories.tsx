import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { exampleReference } from "@/stories/integrations/test-data";
import { expectNoPageOverflow } from "@/stories/reflow";
import { daysBefore } from "@/stories/story-clock";
import { WorkContent } from "./WorkContent";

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

const meta = preview.meta({
	component: WorkContent,
	render: (args) => (
		<div className={args.level === 3 ? "mx-auto max-w-xl" : "mx-auto max-w-3xl"}>
			<WorkContent {...args} />
		</div>
	),
	args: { level: 2, detail: { author, publishedAt, text } },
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
	args: { level: 3, detail: { author, publishedAt, revision: "18", text } },
	globals: { theme: "dark" },
});

export const PublicationOnly = meta.story({
	args: { detail: { publishedAt, author: { ...author, availability: "REMOVED" } } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("Lena Ortiz")).toBeNull();
		await expect(canvas.getByRole("time")).toBeVisible();
	},
});

export const TextOnly = meta.story({
	args: {
		detail: {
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
	args: { detail: {} },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("heading")).toBeNull();
	},
});

export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	args: {
		detail: {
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
		detail: { text, collectionIcon: "📊", collectionColor: "#0356D6" },
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("📊")).toBeNull();
		await expect(canvas.queryByRole("link")).toBeNull();
		await expect(canvas.findByText(/Keep the same scale/u)).resolves.toBeVisible();
	},
});
