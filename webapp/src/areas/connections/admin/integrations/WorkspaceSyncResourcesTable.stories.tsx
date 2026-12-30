import { type ComponentProps, useState } from "react";
import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview from "#.storybook/preview";
import { exampleReference } from "@/stories/integrations/test-data";

import type { SyncResourceState } from "@/api/types.gen";
import { Button } from "@/components/ui/button";
import { expectSettledVisible } from "@/stories/overlay";
import { Stateful } from "@/stories/stateful";
import { daysBefore, minutesBefore } from "@/stories/story-clock";

import { SCM_CLASS_KEYS, WorkspaceSyncResourcesTable } from "./WorkspaceSyncResourcesTable";

type Freshness = SyncResourceState["freshness"];

function scmCounts(syncedAt: Date, freshness: Freshness, scale = 1): SyncResourceState["counts"] {
	return [
		{ key: "issues", label: "Issues", count: 3410 * scale, lastSyncedAt: syncedAt, freshness },
		{
			key: "pullRequests",
			label: "Pull requests",
			count: 1204 * scale,
			lastSyncedAt: syncedAt,
			freshness,
		},
		{ key: "issueComments", label: "Comments", count: 12_882 * scale, lastSyncedAt: undefined },
		{ key: "reviews", label: "Reviews", count: 4120 * scale, lastSyncedAt: undefined },
		{
			key: "reviewComments",
			label: "Review comments",
			count: 9004 * scale,
			lastSyncedAt: undefined,
		},
		{ key: "commits", label: "Commits", count: 28_710 * scale, lastSyncedAt: undefined },
	];
}

const resources: SyncResourceState[] = [
	{
		id: 1,
		externalId: "ls1intum/Artemis",
		reference: exampleReference({
			kind: "scm.repository",
			provider: "GITHUB",
			id: "ls1intum/Artemis",
			title: "ls1intum/Artemis",
		}),
		type: "REPOSITORY",
		counts: scmCounts(minutesBefore(4), "FRESH", 3),
		state: "SYNCED",
		lastSyncedAt: minutesBefore(4),
		freshness: "FRESH",
		itemCount: (3410 + 1204) * 3,
	},
	{
		id: 2,
		externalId: "ls1intum/Athena",
		reference: exampleReference({
			kind: "scm.repository",
			provider: "GITHUB",
			id: "ls1intum/Athena",
			title: "ls1intum/Athena",
		}),
		type: "REPOSITORY",
		counts: [
			{
				key: "issues",
				label: "Issues",
				count: 3410,
				lastSyncedAt: minutesBefore(6),
				freshness: "FRESH",
			},
			{
				key: "pullRequests",
				label: "Pull requests",
				count: 1204,
				lastSyncedAt: minutesBefore(6),
				freshness: "FRESH",
			},
			{ key: "issueComments", label: "Comments", count: 0, lastSyncedAt: undefined },
			{ key: "reviews", label: "Reviews", count: 4120, lastSyncedAt: undefined },
			{ key: "reviewComments", label: "Review comments", count: 0, lastSyncedAt: undefined },
			{ key: "commits", label: "Commits", count: 28_710, lastSyncedAt: undefined },
		],
		state: "SYNCED",
		lastSyncedAt: minutesBefore(6),
		freshness: "FRESH",
		itemCount: 4614,
	},
	{
		id: 3,
		externalId: "ls1intum/Aeolus",
		reference: exampleReference({
			kind: "scm.repository",
			provider: "GITHUB",
			id: "ls1intum/Aeolus",
			title: "ls1intum/Aeolus",
		}),
		type: "REPOSITORY",
		counts: scmCounts(minutesBefore(150), "STALE"),
		state: "SYNCED",
		lastSyncedAt: minutesBefore(150),
		freshness: "STALE",
		itemCount: 4614,
		backfillPercent: 62,
	},
	{
		id: 4,
		externalId: "ls1intum/new-repo",
		reference: exampleReference({
			kind: "scm.repository",
			provider: "GITHUB",
			id: "ls1intum/new-repo",
			title: "ls1intum/new-repo",
		}),
		type: "REPOSITORY",
		counts: [],
		state: "PENDING",
		freshness: "NEVER",
	},
	{
		id: 5,
		externalId: "ls1intum/legacy-mirror",
		reference: exampleReference({
			kind: "scm.repository",
			provider: "GITHUB",
			id: "ls1intum/legacy-mirror",
			title: "ls1intum/legacy-mirror",
		}),
		type: "REPOSITORY",
		counts: scmCounts(daysBefore(11), "VERY_STALE"),
		state: "SYNCED",
		lastSyncedAt: daysBefore(11),
		freshness: "VERY_STALE",
		itemCount: 4614,
	},
];

const channels: SyncResourceState[] = [
	{
		id: 10,
		externalId: "C0123ABCD",
		reference: exampleReference({
			kind: "chat.channel",
			provider: "SLACK",
			id: "C0123ABCD",
			nativeLabel: "#engineering",
		}),
		type: "CHANNEL",
		// Slack withholds message counts.
		counts: [],
		state: "ACTIVE",
		lastSyncedAt: minutesBefore(5),
		freshness: "FRESH",
	},
	{
		id: 11,
		externalId: "C0456EFGH",
		reference: exampleReference({
			kind: "chat.channel",
			provider: "SLACK",
			id: "C0456EFGH",
			nativeLabel: "#design",
		}),
		type: "CHANNEL",
		counts: [],
		state: "PAUSED",
		lastSyncedAt: minutesBefore(400),
		freshness: "VERY_STALE",
	},
];

const collections: SyncResourceState[] = [
	{
		id: 20,
		externalId: "col_handbook",
		reference: exampleReference({
			kind: "docs.collection",
			provider: "OUTLINE",
			id: "col_handbook",
			title: "Engineering Handbook",
		}),
		type: "COLLECTION",
		counts: [
			{
				key: "documents",
				label: "Documents",
				count: 342,
				lastSyncedAt: minutesBefore(8),
				freshness: "FRESH",
			},
		],
		state: "SYNCED",
		lastSyncedAt: minutesBefore(8),
		freshness: "FRESH",
		itemCount: 342,
		upstreamCount: 350,
	},
	{
		id: 21,
		externalId: "col_archive",
		reference: exampleReference({
			kind: "docs.collection",
			provider: "OUTLINE",
			id: "col_archive",
			title: "Archived Notes",
		}),
		type: "COLLECTION",
		counts: [
			{
				key: "documents",
				label: "Documents",
				count: 12,
				lastSyncedAt: daysBefore(9),
				freshness: "VERY_STALE",
			},
		],
		state: "SYNCED",
		lastSyncedAt: daysBefore(9),
		freshness: "VERY_STALE",
		itemCount: 12,
		upstreamCount: 40,
		lastError: "401: the Outline API key was revoked",
	},
];

const zeroCommentsFleet: SyncResourceState[] = [
	{
		id: 30,
		externalId: "acme/api",
		reference: exampleReference({
			kind: "scm.repository",
			provider: "GITHUB",
			id: "acme/api",
			title: "acme/api",
		}),
		type: "REPOSITORY",
		counts: [
			{
				key: "issues",
				label: "Issues",
				count: 2100,
				lastSyncedAt: minutesBefore(7),
				freshness: "FRESH",
			},
			{
				key: "pullRequests",
				label: "Pull requests",
				count: 860,
				lastSyncedAt: minutesBefore(7),
				freshness: "FRESH",
			},
			{ key: "issueComments", label: "Comments", count: 0, lastSyncedAt: undefined },
			{ key: "reviews", label: "Reviews", count: 940, lastSyncedAt: undefined },
			{ key: "reviewComments", label: "Review comments", count: 0, lastSyncedAt: undefined },
			{ key: "commits", label: "Commits", count: 15_400, lastSyncedAt: undefined },
		],
		state: "SYNCED",
		lastSyncedAt: minutesBefore(7),
		freshness: "FRESH",
		itemCount: 2960,
	},
	{
		id: 31,
		externalId: "acme/web",
		reference: exampleReference({
			kind: "scm.repository",
			provider: "GITHUB",
			id: "acme/web",
			title: "acme/web",
		}),
		type: "REPOSITORY",
		counts: [
			{
				key: "issues",
				label: "Issues",
				count: 1330,
				lastSyncedAt: minutesBefore(9),
				freshness: "FRESH",
			},
			{
				key: "pullRequests",
				label: "Pull requests",
				count: 512,
				lastSyncedAt: minutesBefore(9),
				freshness: "FRESH",
			},
			{ key: "issueComments", label: "Comments", count: 0, lastSyncedAt: undefined },
			{ key: "reviews", label: "Reviews", count: 640, lastSyncedAt: undefined },
			{ key: "reviewComments", label: "Review comments", count: 0, lastSyncedAt: undefined },
			{ key: "commits", label: "Commits", count: 9800, lastSyncedAt: undefined },
		],
		state: "SYNCED",
		lastSyncedAt: minutesBefore(9),
		freshness: "FRESH",
		itemCount: 1842,
	},
];

const divergent: SyncResourceState[] = [
	{
		id: 40,
		externalId: "ls1intum/Artemis",
		reference: exampleReference({
			kind: "scm.repository",
			provider: "GITHUB",
			id: "ls1intum/Artemis",
			title: "ls1intum/Artemis",
		}),
		type: "REPOSITORY",
		counts: [
			{
				key: "issues",
				label: "Issues",
				count: 3410,
				lastSyncedAt: minutesBefore(4),
				freshness: "FRESH",
			},
			{
				key: "pullRequests",
				label: "Pull requests",
				count: 1204,
				lastSyncedAt: daysBefore(3),
				freshness: "VERY_STALE",
			},
			{ key: "issueComments", label: "Comments", count: 12_882, lastSyncedAt: undefined },
			{ key: "reviews", label: "Reviews", count: 4120, lastSyncedAt: undefined },
			{ key: "reviewComments", label: "Review comments", count: 9004, lastSyncedAt: undefined },
			{ key: "commits", label: "Commits", count: 28_710, lastSyncedAt: undefined },
		],
		state: "SYNCED",
		lastSyncedAt: minutesBefore(4),
		freshness: "FRESH",
		itemCount: 4614,
	},
];

const manyRepos: SyncResourceState[] = Array.from({ length: 71 }, (_, index) => {
	if (index === 37) {
		return {
			id: 1000 + index,
			externalId: "ls1intum/legacy-mirror",
			reference: exampleReference({
				kind: "scm.repository",
				provider: "GITHUB",
				id: "ls1intum/legacy-mirror",
				title: "ls1intum/legacy-mirror",
			}),
			type: "REPOSITORY",
			counts: scmCounts(daysBefore(9), "VERY_STALE"),
			state: "SYNCED",
			lastSyncedAt: daysBefore(9),
			freshness: "VERY_STALE",
			itemCount: 4614,
		} satisfies SyncResourceState;
	}
	const suffix = String(index + 1).padStart(2, "0");
	return {
		id: 1000 + index,
		externalId: `ls1intum/service-${suffix}`,
		reference: exampleReference({
			kind: "scm.repository",
			provider: "GITHUB",
			id: `ls1intum/service-${suffix}`,
			title: `ls1intum/service-${suffix}`,
		}),
		type: "REPOSITORY",
		counts: scmCounts(minutesBefore(4 + index), "FRESH"),
		state: "SYNCED",
		lastSyncedAt: minutesBefore(4 + index),
		freshness: "FRESH",
		itemCount: 4614,
	} satisfies SyncResourceState;
});

const longNames: SyncResourceState[] = [
	{
		id: 200,
		externalId:
			"a-very-long-organisation-name/an-even-longer-repository-name-that-overflows-the-column",
		reference: exampleReference({
			kind: "scm.repository",
			provider: "GITHUB",
			id: "a-very-long-organisation-name/an-even-longer-repository-name-that-overflows-the-column",
			title:
				"a-very-long-organisation-name/an-even-longer-repository-name-that-overflows-the-column",
		}),
		type: "REPOSITORY",
		counts: scmCounts(minutesBefore(30), "FRESH"),
		state: "SYNCED",
		lastSyncedAt: minutesBefore(30),
		freshness: "FRESH",
		itemCount: 4614,
	},
];

const facetMix = [
	{
		id: 50,
		externalId: "acme/fresh-service",
		reference: exampleReference({
			kind: "scm.repository",
			provider: "GITHUB",
			id: "acme/fresh-service",
			title: "acme/fresh-service",
		}),
		type: "REPOSITORY",
		counts: scmCounts(minutesBefore(4), "FRESH"),
		state: "SYNCED",
		lastSyncedAt: minutesBefore(4),
		freshness: "FRESH",
		itemCount: 4614,
	},
	{
		id: 51,
		externalId: "acme/stale-service",
		reference: exampleReference({
			kind: "scm.repository",
			provider: "GITHUB",
			id: "acme/stale-service",
			title: "acme/stale-service",
		}),
		type: "REPOSITORY",
		counts: scmCounts(daysBefore(11), "VERY_STALE"),
		state: "SYNCED",
		lastSyncedAt: daysBefore(11),
		freshness: "VERY_STALE",
		itemCount: 4614,
	},
] satisfies [SyncResourceState, SyncResourceState];

/**
 * Swaps the row set on click, so `resources` is the one prop the story owns rather than passes.
 * Everything else still arrives as args, so the Controls panel keeps working.
 */
function FacetFallbackHarness(
	props: Omit<ComponentProps<typeof WorkspaceSyncResourcesTable>, "resources">,
) {
	const [healed, setHealed] = useState(false);
	const withAttention: SyncResourceState[] = [
		{
			id: 60,
			externalId: "acme/fresh-service",
			reference: exampleReference({
				kind: "scm.repository",
				provider: "GITHUB",
				id: "acme/fresh-service",
				title: "acme/fresh-service",
			}),
			type: "REPOSITORY",
			counts: scmCounts(minutesBefore(4), "FRESH"),
			state: "SYNCED",
			lastSyncedAt: minutesBefore(4),
			freshness: "FRESH",
			itemCount: 4614,
		},
		{
			id: 61,
			externalId: "acme/stale-service",
			reference: exampleReference({
				kind: "scm.repository",
				provider: "GITHUB",
				id: "acme/stale-service",
				title: "acme/stale-service",
			}),
			type: "REPOSITORY",
			counts: scmCounts(daysBefore(11), "VERY_STALE"),
			state: "SYNCED",
			lastSyncedAt: daysBefore(11),
			freshness: "VERY_STALE",
			itemCount: 4614,
		},
	];
	const allFresh = withAttention.map((resource) =>
		resource.id === 61
			? {
					...resource,
					counts: scmCounts(minutesBefore(6), "FRESH"),
					lastSyncedAt: minutesBefore(6),
					freshness: "FRESH" as const,
				}
			: resource,
	);
	return (
		<div className="space-y-3">
			<Button variant="outline" size="sm" onClick={() => setHealed(true)}>
				Sync the stale repository
			</Button>
			<WorkspaceSyncResourcesTable {...props} resources={healed ? allFresh : withAttention} />
		</div>
	);
}

const meta = preview.meta({
	component: WorkspaceSyncResourcesTable,
	parameters: { layout: "padded" },
	args: {
		state: { status: "ready" },
		entry: { kind: "GITHUB", scope: { one: "repository", many: "repositories" } },
		expectedClassKeys: SCM_CLASS_KEYS,
	},
});

export const Default = meta.story({
	args: { resources },
	play: async ({ canvas }) => {
		for (const name of ["Issues", "Pull requests", "Reviews", "Comments", "Commits"]) {
			canvas.getByRole("columnheader", { name });
		}
		canvas.getByRole("columnheader", { name: "Last synced" });
		await expect(canvas.queryByRole("columnheader", { name: "Records" })).toBeNull();
		await expect(canvas.queryByRole("columnheader", { name: "State" })).toBeNull();
		await expect(canvas.queryByRole("columnheader", { name: /synced through/iu })).toBeNull();

		canvas.getByText("ls1intum/Artemis");

		canvas.getByRole("row", { name: /legacy-mirror/u });
	},
});

export const WatermarkDivergence = meta.story({
	args: { resources: divergent },
	play: async ({ canvas }) => {
		canvas.getByLabelText(/last synced longer ago/u);

		await userEvent.hover(canvas.getByText(/ago$/u));
		await expectSettledVisible(
			within(await screen.findByRole("dialog", { name: "Last synced" })).getByText("Pull requests"),
		);
	},
});

export const ZeroCommentsAgainstManyIssues = meta.story({
	args: { resources: zeroCommentsFleet },
	play: async ({ canvas }) => {
		const totals = canvas.getByRole("row", { name: /All repositories/u });
		await userEvent.hover(within(totals).getByText("0"));
		await expectSettledVisible(await screen.findByText(/pipeline may not be running/iu));
	},
});

export const SeventyOneRepositories = meta.story({
	args: { resources: manyRepos },
	play: async ({ canvas, canvasElement }) => {
		const container = canvasElement.querySelector<HTMLElement>('[data-slot="table-container"]');
		await expect(container).not.toBeNull();
		if (container) {
			await expect(container.clientHeight).toBeLessThanOrEqual(
				Math.ceil(window.innerHeight * 0.7) + 2,
			);
			await expect(container.scrollHeight).toBeGreaterThan(container.clientHeight);
		}

		canvas.getByRole("row", { name: /legacy-mirror/u });

		const search = canvas.getByRole("searchbox");
		await userEvent.type(search, "legacy");
		canvas.getByText(/1 of 71 repositories/iu);
	},
});

export const NeverSynced = meta.story({
	args: {
		resources: [
			{
				id: 300,
				externalId: "hephaestustest/fresh-clone",
				reference: exampleReference({
					kind: "scm.repository",
					provider: "GITHUB",
					id: "hephaestustest/fresh-clone",
					title: "hephaestustest/fresh-clone",
				}),
				type: "REPOSITORY",
				counts: [],
				state: "PENDING",
				freshness: "NEVER",
			},
		],
	},
	play: async ({ canvas }) => {
		canvas.getByText("Issues count unavailable");

		canvas.getByText("Never");
		await userEvent.click(canvas.getByText("Never"));
		await expect(await screen.findByRole("dialog", { name: "Last synced" })).toBeVisible();
		await expectSettledVisible(await screen.findByText(/has not synced yet/iu));
	},
});

export const Backfilling = meta.story({
	args: { resources },
	play: async ({ canvas }) => {
		canvas.getByText(/backfilling · 62%/iu);
		canvas.getByRole("progressbar", { name: /backfill progress for ls1intum\/aeolus/iu });
	},
});

export const RowHover = meta.story({
	name: "Resource details",
	args: { resources },
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByText("ls1intum/Artemis"));
		await expect(await screen.findByRole("dialog", { name: /ls1intum\/Artemis/u })).toBeVisible();
		await expectSettledVisible(await screen.findByText("Records"));
		await expectSettledVisible(await screen.findByText(/no backfill date is available/iu));
	},
});

/**
 * Slack channels carry no message counts, since a falling count in a quiet channel would tell who
 * opted out. The table shows no count column and no record total, never a zero.
 */
export const SlackChannels = meta.story({
	args: {
		resources: channels,
		entry: { kind: "SLACK", scope: { one: "channel", many: "channels" } },
		expectedClassKeys: [],
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("columnheader", { name: "Messages" })).toBeNull();
		await expect(canvas.queryByText(/records?$/u)).toBeNull();
		await expect(canvas.queryByRole("columnheader", { name: "Issues" })).toBeNull();
		canvas.getByText("#engineering");
		canvas.getByText("C0123ABCD");
		canvas.getByText("All channels");

		const firstRow = canvas.getByRole("row", { name: /#design/u });
		const timestamp = within(firstRow).getByRole("button", { name: /very stale/iu });
		await userEvent.click(timestamp);
		const popup = await screen.findByRole("dialog", { name: "Last synced" });
		await expect(popup).not.toHaveTextContent(/has not synced yet/u);
		await expect(popup).toHaveTextContent(/\d{2}:\d{2}:\d{2}/u);
	},
});

export const OutlineCollections = meta.story({
	args: {
		resources: collections,
		entry: { kind: "OUTLINE", scope: { one: "collection", many: "collections" } },
		expectedClassKeys: ["documents"],
	},
	play: async ({ canvas }) => {
		canvas.getByRole("columnheader", { name: "Documents" });
		canvas.getByText("Engineering Handbook");
		canvas.getByText("col_handbook");

		const firstRow = canvas.getByRole("row", { name: /Archived Notes/u });
		within(firstRow).getByRole("button", { name: /very stale/iu });

		await userEvent.hover(canvas.getByText("Engineering Handbook"));
		await expectSettledVisible(await screen.findByText("350 records"));

		await userEvent.hover(canvas.getByRole("button", { name: /error for archived notes/iu }));
		await expectSettledVisible(await screen.findByText(/api key was revoked/iu));
	},
});

/** One row for each freshness that the server gives, the ones that need attention first. */
export const EachFreshness = meta.story({
	args: {
		resources: (["UNKNOWN", "FRESH", "NEVER", "STALE", "VERY_STALE"] as const).map(
			(freshness, index): SyncResourceState => ({
				id: index + 1,
				externalId: `acme/${freshness}`,
				reference: exampleReference({
					kind: "scm.repository",
					provider: "GITHUB",
					id: `acme/${freshness}`,
					title: `acme/${freshness}`,
				}),
				type: "REPOSITORY",
				counts: [],
				state: "SYNCED",
				lastSyncedAt: freshness === "NEVER" ? undefined : minutesBefore(200),
				freshness,
			}),
		),
	},
	play: async ({ canvas }) => {
		const rows = canvas.getAllByRole("row").map((row) => row.textContent);
		await expect(rows.slice(1, 6)).toEqual([
			expect.stringMatching(/^acme\/VERY_STALE.*Very stale/u),
			expect.stringMatching(/^acme\/STALE.*, Stale/u),
			expect.stringMatching(/^acme\/NEVER.*Never/u),
			expect.stringMatching(/^acme\/FRESH(?!.*[Ss]tale)/u),
			expect.stringMatching(/^acme\/UNKNOWN(?!.*[Ss]tale)/u),
		]);
		canvas.getByRole("radio", { name: "Needs attention (3)" });
		canvas.getByRole("radio", { name: "Fresh (1)" });
		const name = canvas.getByRole("columnheader", { name: /repository/iu });
		const toggle = within(name).getByRole("button");
		await userEvent.click(toggle);
		await expect(name).toHaveAttribute("aria-sort", "ascending");
		await expect(canvas.getAllByRole("row")[1]).toHaveTextContent(/^acme\/FRESH/u);
		await userEvent.keyboard("{Enter}");
		await expect(name).toHaveAttribute("aria-sort", "descending");
		await userEvent.keyboard("{Enter}");
		await expect(name).toHaveAttribute("aria-sort", "none");
		await expect(toggle).toHaveFocus();
		await expect(canvas.getAllByRole("row").map((row) => row.textContent)).toEqual(rows);
	},
});

const UNRECOGNIZED_FRESHNESS: SyncResourceState = {
	...facetMix[1],
	// @ts-expect-error A value that a newer server could send.
	freshness: "ANCIENT",
};

/** The schedule has no regular interval, or a newer server names a freshness that this build does not know: no row is judged. */
export const NoJudgement = meta.story({
	args: {
		resources: [{ ...facetMix[0], freshness: "UNKNOWN" }, UNRECOGNIZED_FRESHNESS],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("button", { name: /ago$/u })).toHaveLength(2);
		await expect(canvas.queryByText(/stale$/iu)).not.toBeInTheDocument();
		await expect(canvas.queryByRole("radio")).not.toBeInTheDocument();
	},
});

export const FilteredRepository = meta.story({
	args: {
		resources: ["acme/platform/api", "acme/platform/app", "acme/staging/api"].map(
			(name, index): SyncResourceState => ({
				id: index + 1,
				reference: exampleReference({
					provider: "GITHUB",
					kind: "scm.repository",
					id: name,
					title: name,
				}),
				externalId: name,
				type: "REPOSITORY",
				state: "SYNCED",
				counts: scmCounts(minutesBefore(4), "FRESH"),
				lastSyncedAt: minutesBefore(4),
				freshness: "FRESH",
			}),
		),
		search: { query: "acme/platform/api", onChange: fn() },
	},
	render: renderWithSearch,
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("searchbox")).toHaveValue("acme/platform/api");
		canvas.getByRole("cell", { name: /acme\/platform\/api/u });
		await expect(canvas.queryByRole("cell", { name: /acme\/platform\/app/u })).toBeNull();
		await expect(canvas.queryByRole("cell", { name: /acme\/staging\/api/u })).toBeNull();
	},
});

function renderWithSearch(args: ComponentProps<typeof WorkspaceSyncResourcesTable>) {
	return (
		<Stateful initial={args.search?.query ?? ""}>
			{(query, setQuery) => (
				<WorkspaceSyncResourcesTable
					{...args}
					search={{
						query,
						onChange: (next) => {
							args.search?.onChange(next);
							setQuery(next);
						},
					}}
				/>
			)}
		</Stateful>
	);
}

const missingRepositorySearch = { resources, search: { query: "acme/missing", onChange: fn() } };

export const FilteredEmpty = meta.story({
	args: missingRepositorySearch,
	globals: { viewport: { value: "reflow" } },
	render: renderWithSearch,
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("searchbox")).toHaveValue("acme/missing");
		canvas.getByText("No repositories match “acme/missing”.");
	},
});

export const ClearedRepositorySearch = meta.story({
	args: missingRepositorySearch,
	render: renderWithSearch,
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Clear filters" }));
		await expect(args.search?.onChange).toHaveBeenCalledWith("");
		await expect(canvas.getByRole("searchbox")).toHaveValue("");
		await expect(canvas.queryByText(/no repositories match/iu)).toBeNull();
		canvas.getByText("ls1intum/Artemis");
	},
});

export const AttentionFilter = meta.story({
	args: { resources: facetMix },
	play: async ({ canvas }) => {
		canvas.getByText("acme/fresh-service");
		canvas.getByText("acme/stale-service");

		await userEvent.click(canvas.getByRole("radio", { name: /attention \(1\)/iu }));
		canvas.getByText("acme/stale-service");
		await expect(canvas.queryByText("acme/fresh-service")).not.toBeInTheDocument();

		await userEvent.click(canvas.getByRole("radio", { name: /fresh \(1\)/iu }));
		canvas.getByText("acme/fresh-service");
		await expect(canvas.queryByText("acme/stale-service")).not.toBeInTheDocument();
	},
});

export const AttentionFacetFallsBackWhenCleared = meta.story({
	args: { resources: [] },
	render: ({ resources: _ownedByTheHarness, ...args }) => <FacetFallbackHarness {...args} />,
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("radio", { name: /attention \(1\)/iu }));
		canvas.getByText("acme/stale-service");
		await expect(canvas.queryByText("acme/fresh-service")).not.toBeInTheDocument();

		await userEvent.click(canvas.getByRole("button", { name: /sync the stale repository/iu }));

		await expect(canvas.queryByRole("radio", { name: /attention/iu })).not.toBeInTheDocument();
		await expect(
			canvas.queryByText(/no repositories match the current filter/iu),
		).not.toBeInTheDocument();
		canvas.getByText("acme/fresh-service");
	},
});

export const LongNames = meta.story({ args: { resources: longNames } });

export const Loading = meta.story({
	args: { resources: [], state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("table", { name: "repositories", busy: true })).toBeVisible();
	},
});

export const ErrorState = meta.story({
	args: {
		resources: [],
		state: { status: "error", pending: false, error: new Error("Network error"), onRetry: fn() },
	},
	play: async ({ canvas, args }) => {
		await expect(canvas.queryByRole("table")).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(args.state.status === "error" && args.state.onRetry).toHaveBeenCalledOnce();
	},
});

export const Empty = meta.story({ args: { resources: [] } });

export const EmptyGitLab = meta.story({
	args: { entry: { kind: "GITLAB" }, resources: [] },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No projects synced yet")).toBeVisible();
	},
});

export const EmptySlack = meta.story({
	args: { entry: { kind: "SLACK" }, resources: [] },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No channels synced yet")).toBeVisible();
	},
});

export const EmptyOutline = meta.story({
	args: { entry: { kind: "OUTLINE" }, resources: [] },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No collections synced yet")).toBeVisible();
	},
});

/** A failed refresh keeps the rows last read, and their search, under the failure. */
export const RefreshFailed = meta.story({
	args: {
		resources,
		state: {
			status: "ready",
			refreshFailure: { error: { status: 503 }, pending: false, onRetry: fn() },
		},
	},
	play: async ({ canvas }) => {
		canvas.getByText("The repository sync state may be out of date");
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeEnabled();
		await userEvent.type(canvas.getByRole("searchbox"), "Artemis");
		canvas.getByText(/1 of 5 repositories/iu);
		await expect(
			canvas.queryByText("We could not load the repository sync state"),
		).not.toBeInTheDocument();

		await userEvent.type(canvas.getByRole("searchbox"), "-missing");
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeEnabled();
		canvas.getByText(/none of the repositories last read match/iu);
		await expect(canvas.queryByText(/no repositories match/iu)).toBeNull();

		await userEvent.click(canvas.getByRole("button", { name: "Clear filters" }));
		await expect(canvas.getByRole("searchbox")).toHaveValue("");
		canvas.getByText("ls1intum/Artemis");
	},
});

export const RefreshRetrying = meta.story({
	args: {
		resources,
		state: {
			status: "ready",
			refreshFailure: { error: { status: 503 }, pending: true, onRetry: fn() },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Retrying…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		canvas.getByText("ls1intum/Artemis");
	},
});

export const GitLabProject = meta.story({
	args: {
		entry: { kind: "GITLAB", scope: { one: "project", many: "projects" } },
		resources: [
			{
				id: 50,
				externalId: "acme/mobile/app",
				type: "REPOSITORY",
				counts: scmCounts(minutesBefore(4), "FRESH"),
				state: "SYNCED",
				lastSyncedAt: minutesBefore(4),
				freshness: "FRESH",
				reference: exampleReference({
					provider: "GITLAB",
					kind: "scm.repository",
					id: "50",
					host: "code.example.org:8443",
					title: "acme/mobile/app",
				}),
			},
		],
	},
	play: async ({ canvas }) => {
		canvas.getByRole("columnheader", { name: "Merge requests" });
		canvas.getByLabelText("Search projects");
		await expect(canvas.queryByText("Pull requests")).toBeNull();
	},
});
export const UnavailableReference = meta.story({
	args: {
		resources: [
			{
				id: 51,
				externalId: "hidden/restricted",
				type: "REPOSITORY",
				counts: [],
				state: "PENDING",
				freshness: "UNKNOWN",
				reference: { availability: "UNAVAILABLE" },
			},
		],
	},
	play: async ({ canvas, userEvent: interaction }) => {
		await expect(canvas.queryByText("hidden/restricted")).toBeNull();
		canvas.getByText("Unknown");
		await interaction.type(canvas.getByLabelText("Search repositories"), "hidden");
		await expect(canvas.getByText(/No repositories match/u)).toBeVisible();
	},
});
