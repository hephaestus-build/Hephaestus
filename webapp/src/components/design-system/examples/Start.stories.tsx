import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { InlineLink } from "@/components/ui/inline-link";
import { GuideHeader } from "@/stories/GuideHeader";
import { expectNoPageOverflow } from "@/stories/reflow";
import { reviewIds } from "@/stories/review-ids";
import { patternDocs, primitiveDocs } from "@/stories/story-groups";

declare const __INTEGRATION_PAGES__: Readonly<Record<string, string>>;

const providerGuides = [
	[
		"integrations/Overview",
		"Integrations · Start here",
		"./?path=/story/integrations-overview--start-here",
	],
	[
		"integrations/Items/Ladder",
		"Compare reference levels",
		"./?path=/story/integrations-items-ladder--all-levels",
	],
] as const;
const availableGuides = providerGuides.filter(([title]) =>
	Object.values(__INTEGRATION_PAGES__).includes(title),
);

const tasks = [
	[
		"Start a page",
		"Keep the title and content aligned as the page loads. Put the primary action beside the title.",
		[
			["PageLayout", patternDocs("page", "PageLayout")],
			["PageHeader", patternDocs("page", "PageHeader")],
			["PageSkeleton", patternDocs("page", "PageSkeleton")],
		],
	],
	[
		"List records",
		"Use one row per record. Put its name first and the facts that distinguish it below. Keep actions outside links.",
		[
			["Item", primitiveDocs("item")],
			["MetaRow", patternDocs("content", "MetaRow")],
			["RelativeTime", patternDocs("content", "RelativeTime")],
			["StatusBadge", patternDocs("status", "StatusBadge")],
		],
	],
	[
		"Compare columns",
		"Give the table a name. Use stacked rows for records that must fit a phone.",
		[
			["Table", primitiveDocs("table")],
			["DataTableHeader", patternDocs("results", "DataTableHeader")],
		],
	],
	[
		"Filter a list",
		"Keep the search terms when there are no matches. Show the total when it arrives and offer a way to clear filters.",
		[
			["FilterToolbar", patternDocs("results", "FilterToolbar")],
			["ResultCount", patternDocs("results", "ResultCount")],
			["LoadMore", patternDocs("results", "LoadMore")],
		],
	],
	[
		"Handle a request",
		"Announce the first load. Keep the last result during a refresh. Distinguish an empty result from a failed request.",
		[
			["LoadingRegion", primitiveDocs("loading-region")],
			["EmptyState", patternDocs("status", "EmptyState")],
			["QueryErrorAlert", patternDocs("status", "QueryErrorAlert")],
			["PageError", patternDocs("status", "PageError")],
		],
	],
	[
		"Edit a value",
		"Use a field for one input. Group settings that save separately. Keep the draft if a save fails.",
		[
			["Field", primitiveDocs("field")],
			["SettingGroup", patternDocs("forms", "SettingGroup")],
			["FormErrorSummary", patternDocs("forms", "FormErrorSummary")],
		],
	],
	[
		"Show a trend",
		"Name the measure and period. Provide the exact figures in text or a table.",
		[
			["Chart", primitiveDocs("chart")],
			["StatTile", patternDocs("metrics", "StatTile")],
			["BucketBars", patternDocs("metrics", "BucketBars")],
		],
	],
] as const;

function StartGuide() {
	return (
		<main className="mx-auto max-w-5xl space-y-8 px-4 py-6 text-sm sm:px-8 sm:py-10">
			<GuideHeader page="start" />
			<section className="space-y-3 rounded-xl border bg-muted/50 p-5">
				<h2 className="text-lg type-display">What’s new</h2>
				<p className="max-w-prose text-pretty">
					Start with the{" "}
					<InlineLink target="_top" tone="prose" href="./?path=/docs/design-system-library--docs">
						component library
					</InlineLink>
					. Choose <strong>Compare themes</strong> to see light and dark together. Copy the ID below
					a pair to name it in a review.
				</p>
				<div className="flex flex-wrap gap-x-6 gap-y-2">
					{(
						[
							["item", "Record rows", primitiveDocs("item")],
							["ResultCount", "Filtered totals", patternDocs("results", "ResultCount")],
							["loading-region", "Loading announcements", primitiveDocs("loading-region")],
						] as const
					).map(([name, label, href]) => (
						<InlineLink key={name} tone="action" target="_top" href={href}>
							<code className="text-xs">{reviewIds[name]}</code> {label}
						</InlineLink>
					))}
				</div>
			</section>
			<section>
				<h2 className="text-xl type-display">Build from a task</h2>
				<p className="my-3 max-w-prose">
					<InlineLink
						target="_top"
						tone="prose"
						href="./?path=/docs/design-system-readinglist--docs"
					>
						Build a reading list
					</InlineLink>{" "}
					to see a complete page. Filter documents and conversations, open a row and press Escape to
					return. Choose <strong>Show code</strong> for the imports and layout.
				</p>
				<p className="mt-1 mb-4 text-pretty text-muted-foreground">
					Open the component docs. Try a state in Canvas, check its code and follow{" "}
					<strong>Used by</strong> to a product example.
				</p>
				{availableGuides.length > 0 && (
					<section className="mb-5 space-y-2">
						<h3 className="font-semibold">Show work from a connected tool</h3>
						<p className="max-w-prose text-pretty text-muted-foreground">
							Choose how much detail a document, conversation or other reference needs in a
							sentence, a table cell or a title.
						</p>
						<div className="flex flex-wrap gap-x-5 gap-y-2">
							{availableGuides.map(([title, label, href]) => (
								<InlineLink key={title} target="_top" tone="prose" href={href}>
									{label}
								</InlineLink>
							))}
						</div>
					</section>
				)}
				<dl className="divide-y border-y">
					{tasks.map(([task, advice, links]) => (
						<div key={task} className="grid gap-1 py-4 sm:grid-cols-[11rem_minmax(0,1fr)] sm:gap-6">
							<dt className="font-semibold">{task}</dt>
							<dd className="space-y-1.5">
								<p className="max-w-prose text-pretty text-muted-foreground">{advice}</p>
								<div className="flex flex-wrap gap-x-4 gap-y-2">
									{links.map(([name, href]) => (
										<InlineLink key={name} target="_top" tone="prose" href={href}>
											{name}
										</InlineLink>
									))}
								</div>
							</dd>
						</div>
					))}
				</dl>
			</section>
			<section className="space-y-2">
				<h2 className="text-lg type-display">Before you ship</h2>
				<p className="max-w-prose text-pretty">
					Give each distinct state a story. Check the narrowest view with long names. Use Tab to
					reach every action, then close each overlay and check where focus returns.
				</p>
			</section>
		</main>
	);
}

const meta = preview.meta({
	component: StartGuide,
	parameters: { layout: "fullscreen" },
});
export const Start = meta.story({
	play: async ({ canvas }) => {
		for (const [, label, href] of availableGuides) {
			await expect(canvas.getByRole("link", { name: label })).toHaveAttribute("href", href);
		}
		await expect(canvas.getByRole("link", { name: "Item" })).toHaveAttribute(
			"href",
			primitiveDocs("item"),
		);
		await expect(canvas.getByRole("link", { name: "ResultCount" })).toHaveAttribute(
			"href",
			patternDocs("results", "ResultCount"),
		);
	},
});
export const Narrow = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	play: expectNoPageOverflow,
});
