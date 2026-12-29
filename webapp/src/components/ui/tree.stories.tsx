import { checkPattern } from "@ui-sdk/core/testing";
import { FileIcon, FolderIcon, FolderOpenIcon, FolderXIcon, RefreshCwIcon } from "lucide-react";
import { type ComponentProps, useState } from "react";
import { expect, fn, waitFor } from "storybook/test";
import preview from "#.storybook/preview";
import { LoadingRegion } from "@/components/ui/loading-region";

import { Alert, AlertAction, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import {
	Empty,
	EmptyDescription,
	EmptyHeader,
	EmptyMedia,
	EmptyTitle,
} from "@/components/ui/empty";
import { Tree, type TreeItemData, TreeSkeleton, treeFromPaths } from "@/components/ui/tree";

const files = treeFromPaths([
	"src/review/pipeline.ts",
	"src/review/selection.ts",
	"src/review/delivery/github.ts",
	"src/review/delivery/slack.ts",
	"docs/practice-review-pipeline.mdx",
	"README.md",
]);

/** How much of each file a review read, as a coverage tree shows it. */
const COVERAGE: Record<string, string> = {
	"src/review/pipeline.ts": "12 of 14",
	"src/review/selection.ts": "3 of 9",
	"README.md": "1 of 1",
};

const meta = preview.meta({
	component: Tree,
	subcomponents: { TreeSkeleton },
	parameters: { layout: "padded" },
	args: {
		"aria-label": "Files",
		items: files,
		defaultExpanded: ["src", "src/review"],
		renderIcon: (item, { expanded }) => {
			if (!item.children) {
				return <FileIcon />;
			}
			return expanded ? <FolderOpenIcon /> : <FolderIcon />;
		},
	},
	decorators: [
		(Story) => (
			<div className="mx-auto max-w-sm">
				<Story />
			</div>
		),
	],
});

/** The WAI-ARIA tree pattern, checked on the tree with every branch closed. */
export const FollowsTheTreePattern = meta.story({
	args: { defaultExpanded: [] },
	play: async ({ canvas }) => {
		await checkPattern(canvas.getByRole("tree", { name: "Files" }), "tree");
	},
});

/** One tab stop, arrow keys between rows, Right opens a branch and Left closes it. */
export const Default = meta.story({
	parameters: { controls: { include: ["activation", "checkable", "expandOnPress", "disabled"] } },
	argTypes: { activation: { control: "inline-radio", options: ["manual", "automatic"] } },
	args: {
		activation: "manual",
		checkable: false,
		expandOnPress: true,
		disabled: false,
		defaultValue: "src/review/pipeline.ts",
	},
	play: async ({ canvas, userEvent }) => {
		const review = canvas.getByRole("treeitem", { name: "review" });
		await expect(review).toHaveAttribute("aria-expanded", "true");
		review.focus();
		await userEvent.keyboard("{ArrowLeft}");
		await expect(review).toHaveAttribute("aria-expanded", "false");
		await userEvent.keyboard("{ArrowRight}{ArrowDown}");
		await expect(canvas.getByRole("treeitem", { name: "delivery" })).toHaveFocus();
	},
});

/** A trailing count stays out of the row's name, and screen readers hear it as its description. */
export const WithTrailingContent = meta.story({
	args: {
		renderEnd: (item) => {
			const read = COVERAGE[item.value];
			return read === undefined ? null : `${read} lines`;
		},
	},
	play: async ({ canvas }) => {
		const pipeline = canvas.getByRole("treeitem", { name: "pipeline.ts" });
		await expect(pipeline).toHaveAccessibleDescription("12 of 14 lines");
		await expect(
			canvas.getByRole("treeitem", { name: "selection.ts" }),
		).toHaveAccessibleDescription("3 of 9 lines");
		await expect(canvas.getByRole("treeitem", { name: "delivery" })).not.toHaveAttribute(
			"aria-describedby",
		);
	},
});

const linked: TreeItemData[] = [
	{
		value: "src",
		label: "src",
		children: [
			{ value: "src/index.ts", label: "index.ts", href: "#src/index.ts" },
			{ value: "src/routes.ts", label: "routes.ts", href: "#src/routes.ts" },
		],
	},
	{ value: "README.md", label: "README.md", href: "#README.md" },
];

/** A leaf with `href` is a link: Enter runs the tree's action on it, and a branch stays a plain row. */
export const Links = meta.story({
	args: {
		items: linked,
		defaultExpanded: ["src"],
		mode: "none",
		// A caller routes the link itself; the story keeps the frame where it is.
		onAction: fn((_value: string, details: { event?: Event }) => details.event?.preventDefault()),
	},
	play: async ({ args, canvas, userEvent }) => {
		const readme = canvas.getByRole("treeitem", { name: "README.md" });
		await expect(readme.querySelector("a")).toHaveAttribute("href", "#README.md");
		readme.focus();
		await userEvent.keyboard("{Enter}");
		await expect(args.onAction).toHaveBeenCalledWith("README.md", expect.anything());
		await expect(
			canvas.getByRole("treeitem", { name: "src" }).querySelector(":scope > * > a"),
		).toBeNull();
	},
});

const archive: TreeItemData[] = Array.from({ length: 100 }, (_, folder) => ({
	value: `folder-${folder + 1}`,
	label: `folder-${folder + 1}`,
	children: [...Array.from({ length: 100 }).keys()].map((file) => ({
		value: `folder-${folder + 1}/file-${file + 1}.ts`,
		label: `file-${file + 1}.ts`,
	})),
}));

/** Ten thousand files: only the rows near the scroll position render, and End still reaches the last one. */
export const TenThousandFiles = meta.story({
	args: {
		"aria-label": "Archive",
		items: archive,
		defaultExpanded: ["folder-1", "folder-100"],
		windowed: { rowHeight: 32, height: 320 },
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getAllByRole("treeitem").length).toBeLessThan(40);
		const first = canvas.getByRole("treeitem", { name: "folder-1" });
		first.focus();
		await userEvent.keyboard("{End}");
		await waitFor(async () =>
			expect(canvas.getByRole("treeitem", { name: "file-100.ts" })).toHaveFocus(),
		);
		await expect(canvas.getAllByRole("treeitem").length).toBeLessThan(40);
	},
});

/** While the tree loads: rows at the height and indent of real ones, hidden from screen readers. */
export const Loading = meta.story({
	render: () => (
		<LoadingRegion label="Loading files…">
			<TreeSkeleton />
		</LoadingRegion>
	),
	play: async ({ canvas }) => {
		await canvas.findByText("Loading files…");
		await expect(canvas.queryByRole("tree")).toBeNull();
	},
});

/** No files to show: the caller says so with `Empty`, not an empty tree. */
export const EmptyState = meta.story({
	render: () => (
		<Empty>
			<EmptyHeader>
				<EmptyMedia variant="icon">
					<FolderXIcon />
				</EmptyMedia>
				<EmptyTitle>No files yet</EmptyTitle>
				<EmptyDescription>A review lists the files it read here.</EmptyDescription>
			</EmptyHeader>
		</Empty>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No files yet")).toBeVisible();
	},
});

function RecoverFiles(props: ComponentProps<typeof Tree>) {
	const [loaded, setLoaded] = useState(false);
	if (loaded) {
		return <Tree {...props} />;
	}
	return (
		<Alert variant="destructive">
			<FolderXIcon aria-hidden />
			<AlertTitle>We could not load the files</AlertTitle>
			<AlertDescription>Check your connection and try again.</AlertDescription>
			<AlertAction>
				<Button size="sm" variant="outline" onClick={() => setLoaded(true)}>
					<RefreshCwIcon aria-hidden />
					Retry
				</Button>
			</AlertAction>
		</Alert>
	);
}

/** Retry replaces the failed request with the file tree. */
export const Error = meta.story({
	render: (args) => <RecoverFiles {...args} />,
});

export const Retry = meta.story({
	...Error.input,
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("We could not load the files");
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(canvas.queryByRole("alert")).toBeNull();
		await expect(canvas.getByRole("tree", { name: "Files" })).toBeVisible();
	},
});

/** Space checks a whole folder, including its collapsed descendants. */
export const Checkable = meta.story({
	args: {
		checkable: true,
		mode: "none",
		defaultChecked: ["src/review/pipeline.ts"],
		renderIcon: undefined,
	},
	play: async ({ canvas, userEvent }) => {
		const folder = canvas.getByRole("treeitem", { name: "review" });
		await expect(folder).toHaveAttribute("aria-checked", "mixed");
		folder.focus();
		await userEvent.keyboard(" ");
		await expect(folder).toHaveAttribute("aria-checked", "true");
		await expect(canvas.getByRole("treeitem", { name: "delivery" })).toHaveAttribute(
			"aria-checked",
			"true",
		);
		await userEvent.keyboard(" ");
		await expect(folder).toHaveAttribute("aria-checked", "false");
	},
});

export const DarkMode = meta.story({
	globals: { theme: "dark" },
});

/** The padded story frame and the expanded tree both fit a 320 px screen. */
export const Reflow = meta.story({
	...WithTrailingContent.input,
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		const tree = canvas.getByRole("tree", { name: "Files" });
		const page = document.documentElement;
		await expect(page.scrollWidth).toBeLessThanOrEqual(page.clientWidth);
		await expect(tree.scrollWidth).toBeLessThanOrEqual(tree.clientWidth);
		const name = canvas.getByText("pipeline.ts");
		const count = canvas.getByText("12 of 14 lines");
		await expect(name.getBoundingClientRect().right).toBeLessThanOrEqual(
			count.getBoundingClientRect().left,
		);
	},
});

/** A controlled branch keeps its row description until its owner accepts the change. */
export const Controlled = meta.story({
	args: {
		defaultExpanded: undefined,
		expanded: [],
		onExpandedChange: fn<NonNullable<ComponentProps<typeof Tree>["onExpandedChange"]>>(
			(_next, details) => details.cancel(),
		),
		renderEnd: (item, state) => item.children && (state.expanded ? "Expanded" : "Folded"),
	},
	play: async ({ args, canvas, userEvent }) => {
		const folder = canvas.getByRole("treeitem", { name: "src" });
		folder.focus();
		await userEvent.keyboard("{ArrowRight}");
		await expect(args.onExpandedChange).toHaveBeenCalledWith(
			["src"],
			expect.objectContaining({ reason: "list-navigation" }),
		);
		await expect(folder).toHaveAttribute("aria-expanded", "false");
		await expect(folder).toHaveAccessibleDescription("Folded");
	},
});
