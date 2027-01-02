import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";

import { InlineLink } from "@/components/ui/inline-link";
import { GuideHeader } from "@/stories/GuideHeader";
import { expectNoPageOverflow } from "@/stories/reflow";
import { type ReviewEntry, reviewPages } from "@/stories/review-pages";
import { groupLabels, patternGroups, productModules, rootLabels } from "@/stories/story-groups";

interface ReviewIndex {
	pages: readonly ReviewEntry[];
	levels: readonly ReviewEntry[];
	parts: readonly ReviewEntry[];
}

declare const __REVIEW_INDEX__: ReviewIndex;
// The build writes the whole index in place of each use of this name, so the file uses it once.
const REVIEW_INDEX = __REVIEW_INDEX__;

const story = (id: string) => `./?path=/story/${id}`;
const docs = (id: string) => `./?path=/docs/${id}`;

function Examples({ entry }: { entry: ReviewEntry }) {
	return (
		<InlineLink
			target="_top"
			tone="count"
			href={docs(entry.docs)}
			aria-label={`${entry.stories} examples of ${entry.name}`}
		>
			{entry.stories} examples
		</InlineLink>
	);
}

interface Row {
	entry: ReviewEntry;
	what?: string;
}

function Rows({ label, rows, start }: { label: string; rows: readonly Row[]; start: number }) {
	return (
		<ol aria-label={label} start={start} className="divide-y border-y">
			{rows.map(({ entry, what }, index) => (
				<li
					key={entry.file}
					className="grid grid-cols-[2rem_minmax(0,1fr)] gap-x-2 py-2.5 sm:grid-cols-[2rem_minmax(0,16rem)_minmax(0,1fr)_auto] sm:gap-x-4"
				>
					<span aria-hidden className="text-muted-foreground tabular-nums">
						{start + index}
					</span>
					<InlineLink target="_top" tone="prose" href={story(entry.open)}>
						{entry.name}
					</InlineLink>
					<span className="col-start-2 text-pretty text-muted-foreground sm:col-start-3">
						{what}
					</span>
					<span className="col-start-2 sm:col-start-4">
						<Examples entry={entry} />
					</span>
				</li>
			))}
		</ol>
	);
}

/** The folders between the root and the component, as the sidebar names them. */
function groupOf({ title }: ReviewEntry) {
	const [root = "", ...folders] = title.split("/").slice(0, -1);
	const [first = "", ...rest] = folders;
	return {
		root,
		group:
			root === "modules" ? (productModules.find(({ id }) => id === first)?.name ?? first) : first,
		rest: rest.join(" / "),
	};
}

function Parts({ entries, root }: { entries: readonly ReviewEntry[]; root: string }) {
	const groups = new Map<string, ReviewEntry[]>();
	for (const entry of entries) {
		const { root: entryRoot, group } = groupOf(entry);
		if (entryRoot === root) {
			groups.set(group, [...(groups.get(group) ?? []), entry]);
		}
	}
	// The groups of the patterns follow the order of the sidebar.
	const order: string[] = Object.values(patternGroups);
	const sorted = [...groups].sort(([a], [b]) => order.indexOf(a) - order.indexOf(b));
	return (
		<dl className="divide-y border-y">
			{sorted.map(([group, members]) => (
				<div key={group} className="grid gap-1 py-3 sm:grid-cols-[11rem_minmax(0,1fr)] sm:gap-6">
					<dt className="font-semibold">
						{groupLabels[group] ?? group}{" "}
						<span className="font-normal text-muted-foreground">({members.length})</span>
					</dt>
					<dd className="flex flex-wrap gap-x-4 gap-y-1.5">
						{members.map((entry) => (
							<InlineLink key={entry.file} target="_top" tone="prose" href={docs(entry.docs)}>
								{[groupOf(entry).rest, entry.name].filter(Boolean).join(" / ")}
							</InlineLink>
						))}
					</dd>
				</div>
			))}
		</dl>
	);
}

interface ReviewGuideProps {
	/** What the story files hold. Storybook reads it when it starts. */
	index?: ReviewIndex;
}

/**
 * Each page of the product in the order of review, then the details that open over a page, then the shared parts.
 * The order of the pages is in `review-pages.ts`. Everything else comes from the story files.
 * A page that has no place in the order yet shows under "Not placed yet", so no page is hidden.
 */
function ReviewGuide({ index = REVIEW_INDEX }: ReviewGuideProps) {
	const byFile = new Map(index.pages.map((entry) => [entry.file, entry]));
	let count = 0;
	const readers = reviewPages.map(({ reader, hint, pages }) => {
		const rows = pages.flatMap(([file, what]) => {
			const entry = byFile.get(file);
			byFile.delete(file);
			return entry ? [{ entry, what }] : [];
		});
		const start = count + 1;
		count += rows.length;
		return { reader, hint, rows, start };
	});
	const unplaced = [...byFile.values()].map((entry) => ({ entry }));
	return (
		<main className="mx-auto max-w-5xl space-y-10 px-4 py-6 text-sm sm:px-8 sm:py-10">
			<GuideHeader page="review" />
			<p className="max-w-prose text-pretty">
				Review the product in this order. A name opens the page in Canvas. The count opens its docs
				page, which shows each state of the page that has a story. To see a state in both themes,
				choose <strong>Compare themes</strong> there.
			</p>
			<section className="space-y-6">
				<h2 className="text-xl type-display">Pages ({index.pages.length})</h2>
				{readers.map(({ reader, hint, rows, start }) => (
					<section key={reader} className="space-y-2">
						<h3 className="font-semibold">{reader}</h3>
						<p className="max-w-prose text-pretty text-muted-foreground">{hint}</p>
						<Rows label={reader} rows={rows} start={start} />
					</section>
				))}
				{unplaced.length > 0 && (
					<section className="space-y-2">
						<h3 className="font-semibold">Not placed yet</h3>
						<p className="max-w-prose text-pretty text-muted-foreground">
							These pages have the <code>page</code> tag and no place in{" "}
							<code>src/stories/review-pages.ts</code>.
						</p>
						<Rows label="Not placed yet" rows={unplaced} start={count + 1} />
					</section>
				)}
			</section>
			<section className="space-y-3">
				<h2 className="text-xl type-display">
					Details that open over a page ({index.levels.length})
				</h2>
				<p className="max-w-prose text-pretty text-muted-foreground">
					A row of a page opens a level of the detail drawer. A name opens the level in Canvas.
				</p>
				<Rows
					label="Details"
					rows={index.levels.map((entry) => ({ entry, what: groupOf(entry).group }))}
					start={1}
				/>
			</section>
			<section className="space-y-3">
				<h2 className="text-xl type-display">Shared parts</h2>
				<p className="max-w-prose text-pretty text-muted-foreground">
					A name opens the docs page of the part. The primitives are in the{" "}
					<InlineLink target="_top" tone="prose" href={docs("foundations-library--docs")}>
						component library
					</InlineLink>
					.
				</p>
				<h3 className="pt-2 font-semibold">{rootLabels.patterns}</h3>
				<Parts entries={index.parts} root="patterns" />
				<h3 className="pt-2 font-semibold">{rootLabels.domain}</h3>
				<Parts entries={index.parts} root="domain" />
				<h3 className="pt-2 font-semibold">{rootLabels.integrations}</h3>
				<Parts entries={index.parts} root="integrations" />
			</section>
		</main>
	);
}

const meta = preview.meta({
	component: ReviewGuide,
	parameters: { layout: "fullscreen" },
});

/** Each story file with the `page` tag has a row, and the first row of a reader opens its first page. */
export const Review = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { name: `Pages (${REVIEW_INDEX.pages.length})` }),
		).toBeVisible();
		const member = within(canvas.getByRole("list", { name: "A member" }));
		await expect(member.getByRole("link", { name: "Work Page" })).toHaveAttribute(
			"href",
			"./?path=/story/modules-context-queries-work-workpage--workspace",
		);
		await expect(member.getByRole("link", { name: "GitLab: Work Page" })).toHaveAttribute(
			"href",
			"./?path=/story/integrations-gitlab-components-workpage--default",
		);
		await expect(canvas.getByRole("link", { name: "Empty State" })).toHaveAttribute(
			"href",
			"./?path=/docs/patterns-status-and-errors-emptystate--docs",
		);
		await expect(canvas.queryByRole("heading", { name: "Not placed yet" })).toBeNull();
		const rows = canvas
			.getAllByRole("list")
			.flatMap((list) => within(list).getAllByRole("listitem"));
		await expect(rows).toHaveLength(REVIEW_INDEX.pages.length + REVIEW_INDEX.levels.length);
	},
});

const NEW_PAGE = {
	file: "modules/context/queries/work/NewPage",
	title: "modules/context/queries/work/NewPage",
	name: "New Page",
	docs: "modules-context-queries-work-newpage--docs",
	open: "modules-context-queries-work-newpage--default",
	stories: 3,
};

/** A page with the tag and without a place still shows, after the placed pages. */
export const PageWithoutAPlace = meta.story({
	args: { index: { ...REVIEW_INDEX, pages: [...REVIEW_INDEX.pages, NEW_PAGE] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Not placed yet" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: "New Page" })).toHaveAttribute(
			"href",
			"./?path=/story/modules-context-queries-work-newpage--default",
		);
		await expect(canvas.getByRole("link", { name: "3 examples of New Page" })).toHaveAttribute(
			"href",
			"./?path=/docs/modules-context-queries-work-newpage--docs",
		);
	},
});

export const Narrow = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	play: expectNoPageOverflow,
});
