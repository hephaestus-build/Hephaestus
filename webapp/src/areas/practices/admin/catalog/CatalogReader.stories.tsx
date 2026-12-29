import { useState } from "react";
import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { ManageButton } from "@/components/patterns/page/ManagePage";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { mockPracticeDefinitionOptions, mockIssueReviewFields } from "@/mocks/fixtures/practice";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";
import type { CatalogSearch } from "./catalog-search";
import { CatalogReader } from "./CatalogReader";
import { catalogPractice, catalogPracticeDefinition, catalogGroup } from "./fixtures";

const packaging = catalogGroup();
const definition = catalogPracticeDefinition();
const update = catalogPractice({
	groupSlug: packaging.slug,
	definition,
	shipped: { ...definition, criteria: "Explain why the change is necessary and how to verify it." },
	state: "UPDATE_WAITING",
	changeKind: "REVIEW",
});
const renamed = catalogPractice({
	groupSlug: packaging.slug,
	slug: "explain-the-issue",
	kind: "scm.issue",
	definition: catalogPracticeDefinition({ ...mockIssueReviewFields, name: "Explain the issue" }),
	shipped: catalogPracticeDefinition({
		...mockIssueReviewFields,
		name: "Explain the problem and its impact",
	}),
	state: "UPDATE_WAITING",
	changeKind: "WORDING",
});
const catalog = {
	groups: [packaging],
	practices: [
		update,
		{
			...renamed,
			excluded: true,
			offered: false,
			state: "FROM_HEPHAESTUS" as const,
			changeKind: "NONE" as const,
			shipped: renamed.definition,
		},
	],
};

const meta = preview.meta({
	component: CatalogReader,
	tags: ["page"],
	decorators: [withStandardPage],
	parameters: { layout: "fullscreen" },
	args: {
		catalog,
		options: mockPracticeDefinitionOptions,
		search: {},
		onKeep: fn(),
		onSearchChange: fn(),
	},
	render: (args) => <CatalogStory {...args} />,
});
function CatalogStory(args: React.ComponentProps<typeof CatalogReader>) {
	const [search, setSearch] = useState<CatalogSearch>(args.search);
	return (
		<PageLayout>
			<PageHeader
				title="Practice catalog"
				actions={<ManageButton render={<a href="/admin/catalog/manage" />} />}
			/>
			<CatalogReader
				{...args}
				search={search}
				onSearchChange={(next) => {
					setSearch(next);
					args.onSearchChange(next);
				}}
			/>
		</PageLayout>
	);
}
export const ReviewRules = meta.story();
export const Wording = meta.story({
	args: { catalog: { groups: [packaging], practices: [renamed] } },
});
export const MultipleUpdates = meta.story({
	args: {
		catalog: {
			groups: [
				{
					...packaging,
					state: "UPDATE_WAITING",
					changeKind: "PRESENTATION",
					shipped: { ...packaging, name: "Ready for review" },
				},
			],
			practices: [
				update,
				renamed,
				catalogPractice({
					slug: "retired",
					definition: catalogPracticeDefinition({ name: "Retain historical references" }),
					state: "NO_LONGER_SHIPPED",
					shipped: null,
				}),
			],
		},
	},
});
export const ReviewUpdates = meta.story({
	args: { ...MultipleUpdates.input.args, search: { review: true } },
});
export const Keeping = meta.story({ args: { keeping: update, search: { review: true } } });
export const Empty = meta.story({ args: { catalog: { groups: [], practices: [] } } });
export const NoMatches = meta.story({ args: { search: { q: "no match" } } });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async () => expectNoPageOverflow(),
});
export const KeepSavedVersion = meta.story({
	args: { search: { review: true } },
	play: async ({ canvas, userEvent, args }) => {
		await expect(
			canvas.getByText("Explain why the change is necessary and how to verify it."),
		).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Keep saved version" }));
		await expect(args.onKeep).toHaveBeenCalledWith(update);
	},
});
