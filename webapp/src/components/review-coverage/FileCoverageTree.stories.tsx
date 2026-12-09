import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import {
	expectNoPageOverflow,
	expectReachableControls,
	expectWithinViewport,
} from "@/stories/reflow";

import type {
	ReviewCoverageFile,
	ReviewCoveragePractice,
	ReviewFileCoverage,
	ReviewPair,
	ReviewPairStatus,
} from "@tumaet/hephaestus-sdk/generated/types.gen";
import { WITHHELD_CONTENT } from "@/components/practice-vocabulary/review-content-state";

import { FileCoverageTree } from "./FileCoverageTree";

function pair(
	practiceSlug: string,
	status: ReviewPairStatus,
	resultId: string | null = null,
): ReviewPair {
	return { practiceSlug, status, reason: null, resultId };
}

const COUNTS = { listed: 0, notReviewed: 0, reused: 0, reviewed: 0, withheld: 0 };

const TESTS: ReviewCoveragePractice = {
	practiceSlug: "tests",
	practiceName: "Tests cover the change",
	level: "MEMBER",
	item: null,
	counts: COUNTS,
};
const DOCS: ReviewCoveragePractice = {
	...TESTS,
	practiceSlug: "docs",
	practiceName: "Docs explain it",
};
const LICENSE: ReviewCoveragePractice = {
	practiceSlug: "license",
	practiceName: "The repository states its license",
	level: "ITEM",
	item: pair("license", "JUDGED", "r-license"),
	counts: COUNTS,
};

const PIPELINE: ReviewCoverageFile = {
	path: "src/review/pipeline.ts",
	pairs: [pair("tests", "JUDGED", "r1"), pair("docs", "REUSED", "r2")],
};

const COVERAGE: ReviewFileCoverage = {
	reviewId: "review-1",
	status: "CLOSED",
	contentState: "SHOWN",
	practices: [LICENSE, TESTS, DOCS],
	files: [
		PIPELINE,
		{
			path: "src/review/selection.ts",
			pairs: [pair("tests", "NOT_REVIEWED"), pair("docs", "JUDGED", "r3")],
		},
		{
			path: "src/review/delivery.ts",
			pairs: [pair("tests", "JUDGED", "r4"), pair("docs", "WITHHELD")],
		},
		{ path: "README.md", pairs: [pair("docs", "JUDGED", "r5")] },
	],
	fileCount: 4,
	truncated: false,
	excluded: [
		{ path: "assets/logo.png", reason: "BINARY_FILE" },
		{ path: "data/dump.sql", reason: "FILE_TOO_LARGE" },
	],
	excludedCount: 2,
	excludedTruncated: false,
};

const meta = preview.meta({
	component: FileCoverageTree,
	parameters: { layout: "padded" },
	args: {
		state: { status: "ready", coverage: COVERAGE },
		observationHref: (resultId: string) => `#observation-${resultId}`,
	},
	decorators: [
		(Story) => (
			<div className="max-w-2xl">
				<Story />
			</div>
		),
	],
});

/** A closed review: each folder rolls up its files, and a withheld pair is counted apart from the mark. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		const files = canvas.getByRole("tree", { name: "Per file" });
		await expect(files).toBeVisible();
		await expect(canvas.getByRole("treeitem", { name: "src" })).toHaveAccessibleDescription(
			/Partly reviewed · 1 withheld/u,
		);
		await expect(canvas.getByRole("treeitem", { name: "README.md" })).toHaveAccessibleDescription(
			/Reviewed/u,
		);
		await expect(canvas.getByText("The repository states its license")).toBeVisible();
		await expect(canvas.getByText(/1 file\. Binary files/u)).toBeVisible();
	},
});

/** A practice row opens its observation. */
export const OpensTheObservation = meta.story({
	args: {
		state: {
			status: "ready",
			coverage: { ...COVERAGE, files: [PIPELINE], fileCount: 1 },
		},
	},
	play: async ({ canvas, userEvent }) => {
		const src = canvas.getByRole("treeitem", { name: "src" });
		src.focus();
		await userEvent.keyboard(
			"{ArrowRight}{ArrowDown}{ArrowRight}{ArrowDown}{ArrowRight}{ArrowDown}",
		);
		await expect(canvas.getByRole("link", { name: "Tests cover the change" })).toHaveAttribute(
			"href",
			"#observation-r1",
		);
	},
});

/** A team review whose observation this reader may not open: the row keeps its mark and has no link. */
export const ObservationNotOpenable = meta.story({
	args: {
		state: {
			status: "ready",
			coverage: {
				...COVERAGE,
				practices: [TESTS],
				files: [{ path: "README.md", pairs: [pair("tests", "JUDGED")] }],
				fileCount: 1,
			},
		},
	},
	play: async ({ canvas, userEvent }) => {
		canvas.getByRole("treeitem", { name: "README.md" }).focus();
		await userEvent.keyboard("{ArrowRight}");
		await expect(canvas.getByRole("treeitem", { name: "Tests cover the change" })).toBeVisible();
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});

/** Every observation in a file was withheld: the file shows only Withheld, never Not reviewed. */
export const AllWithheld = meta.story({
	args: {
		state: {
			status: "ready",
			coverage: {
				...COVERAGE,
				practices: [TESTS, DOCS],
				files: [
					{ path: "README.md", pairs: [pair("tests", "WITHHELD"), pair("docs", "WITHHELD")] },
				],
				fileCount: 1,
			},
		},
	},
	play: async ({ canvas }) => {
		const readme = canvas.getByRole("treeitem", { name: "README.md" });
		await expect(readme).toHaveAccessibleDescription("Withheld");
	},
});

/** A review with whole-repository practices and no file practices. */
export const WholeRepositoryOnly = meta.story({
	args: {
		state: {
			status: "ready",
			coverage: {
				...COVERAGE,
				practices: [LICENSE],
				files: [],
				fileCount: 0,
				excluded: [],
				excludedCount: 0,
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Whole repository" })).toBeVisible();
		await expect(
			canvas.getByRole("link", { name: "The repository states its license" }),
		).toHaveAttribute("href", "#observation-r-license");
		await expect(canvas.queryByRole("tree")).toBeNull();
	},
});

export const ReviewedVersion = meta.story({
	args: {
		itemHeading: "The reviewed version",
		state: {
			status: "ready",
			coverage: {
				...COVERAGE,
				practices: [
					{
						practiceSlug: "name-people",
						practiceName: "Name the people the journey serves",
						level: "ITEM",
						item: pair("name-people", "JUDGED", "r-journey"),
						counts: COUNTS,
					},
				],
				files: [],
				fileCount: 0,
				excluded: [],
				excludedCount: 0,
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "The reviewed version" })).toBeVisible();
	},
});

/** More files than the read carries: the page says how many it shows. */
export const Truncated = meta.story({
	args: {
		state: { status: "ready", coverage: { ...COVERAGE, truncated: true, fileCount: 12_480 } },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Shows the first 4 of 12,480 files.")).toBeVisible();
	},
});

/** Without the inventory's list (none, or expired), the page says it does not list the left-out files, never "0". */
export const ExcludedNoLongerKnown = meta.story({
	args: {
		state: {
			status: "ready",
			coverage: { ...COVERAGE, excluded: null, excludedCount: null, excludedTruncated: null },
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("This review does not list the files it left out."),
		).toBeVisible();
		await expect(canvas.queryByText(/0 files/u)).toBeNull();
	},
});

/** The reviewed version is gone: no paths, and the cause is not named. */
export const Unavailable = meta.story({
	args: {
		state: {
			status: "ready",
			coverage: { ...COVERAGE, contentState: "UNAVAILABLE", files: [], practices: [] },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(WITHHELD_CONTENT.UNAVAILABLE)).toBeVisible();
		await expect(canvas.queryByRole("tree")).toBeNull();
	},
});

export const Empty = meta.story({
	args: {
		state: {
			status: "ready",
			coverage: {
				...COVERAGE,
				practices: [],
				files: [],
				fileCount: 0,
				excluded: [],
				excludedCount: 0,
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No files in this review")).toBeVisible();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas, canvasElement }) => {
		await expect(canvasElement.querySelector('[data-slot="tree-skeleton"]')).not.toBeNull();
		await expect(canvas.queryByRole("tree")).toBeNull();
	},
});

export const Error = meta.story({
	args: { state: { status: "error", pending: false, error: { status: 500 }, onRetry: fn() } },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText("We could not load the files this review covered")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: /Try again|Retry/u }));
		if (args.state.status === "error") {
			await expect(args.state.onRetry).toHaveBeenCalledOnce();
		}
	},
});

export const Reflow = meta.story({
	...OpensTheObservation.input,
	globals: { viewport: { value: "reflow" } },
	parameters: { chromatic: { viewports: [320] } },
	play: async ({ canvas, userEvent }) => {
		const src = canvas.getByRole("treeitem", { name: "src" });
		src.focus();
		await userEvent.keyboard(
			"{ArrowRight}{ArrowDown}{ArrowRight}{ArrowDown}{ArrowRight}{ArrowDown}",
		);
		await expectNoPageOverflow();
		const tree = within(canvas.getByRole("tree", { name: "Per file" }));
		await expectReachableControls(
			["src", "review", "pipeline.ts", "Tests cover the change", "Docs explain it"].map((name) =>
				tree.getByRole("treeitem", { name }),
			),
		);
		const observation = tree.getByRole("link", { name: "Tests cover the change" });
		observation.scrollIntoView({ block: "nearest", inline: "nearest" });
		await expectWithinViewport(observation);
	},
});
