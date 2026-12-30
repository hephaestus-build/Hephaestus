import { CopyIcon, PanelRightOpenIcon } from "lucide-react";
import { expect, fn, screen, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import { DrawerBody } from "@/components/ui/drawer";
import { withPageBehind } from "@/stories/decorators";
import { InLevelStack } from "@/stories/level-stack";
import { settledDrawerPanel } from "@/stories/overlay";
import { expectNoPanelOverflow } from "@/stories/reflow";
import { GitHubIcon } from "@/stories/tool-marks";

import { itemLevel } from "./level-kinds";
import { LevelActions } from "./LevelActions";
import { LevelBar } from "./LevelBar";
import { WorkLevelLink } from "./WorkLevelLink";

const GITHUB = { name: "GitHub", mark: GitHubIcon };
const copyLink = fn();
const PULL_REQUEST = itemLevel("1131");
const TITLE = "fix(ingest): drop a reading that the batch already holds";

const meta = preview.meta({
	component: LevelBar,
	parameters: { docs: isolatedDocs, layout: "fullscreen" },
	decorators: [withPageBehind],
	args: {
		path: {
			behind: [
				{ label: "Work", depth: 0 },
				{ label: "Review requests", depth: 1, personal: true },
			],
			onClose: fn(),
		},
		nested: true,
		current: "#783",
		title: `Pull request #783: ${TITLE}`,
		description: "In tidewater-project/tidewater, open",
		step: {
			noun: "pull request",
			previous: <WorkLevelLink level={itemLevel("1129")} />,
			next: <WorkLevelLink level={itemLevel("1132")} />,
		},
		actions: (
			<LevelActions
				tool={{ ...GITHUB, href: "https://github.example/tidewater-project/tidewater/pull/783" }}
				actions={[
					{ label: "Copy link", icon: CopyIcon, onSelect: copyLink },
					{ label: "Open as page", icon: PanelRightOpenIcon, render: <a href="#page" /> },
				]}
			/>
		),
	},
	argTypes: {
		path: { control: false },
		step: { control: false },
		actions: { control: false },
	},
	render: (args) => (
		<InLevelStack entry={PULL_REQUEST} path={args.path}>
			{(level) => (
				<>
					<LevelBar {...args} {...level} nested={args.nested ?? level.nested} />
					<DrawerBody>
						<p className="text-lg font-medium wrap-anywhere">
							{TITLE} <span className="font-normal text-muted-foreground">#783</span>
						</p>
						<p className="text-sm text-muted-foreground">
							The tool draws its own header and the work here.
						</p>
					</DrawerBody>
				</>
			)}
		</InLevelStack>
	),
});

/**
 * The bar is the path row alone. The tool's own header follows as the first thing of the body, and
 * the drawer still has a name: the plain title, for a screen reader.
 */
export const Default = meta.story({
	play: async () => {
		const panel = await settledDrawerPanel();
		await expect(screen.getByRole("dialog")).toHaveAccessibleName(`Pull request #783: ${TITLE}`);
		await expect(screen.getByRole("dialog")).toHaveAccessibleDescription(
			"In tidewater-project/tidewater, open",
		);
		// The name of a person's work is not for the page tools: the crumb and the hidden title.
		const path = within(within(panel).getByRole("list", { name: "Path" }));
		await expect(path.getByText("#783").closest("[data-agent-hidden]")).not.toBeNull();
		await expect(within(panel).getByText(`Pull request #783: ${TITLE}`)).toHaveAttribute(
			"data-agent-hidden",
		);
		// The hidden title is no heading. The tool's own header in the body is the level's `h2`.
		await expect(within(panel).queryByRole("heading", { name: /^Pull request #783/u })).toBeNull();
		await expect(within(panel).getByRole("link", { name: "Next pull request" })).toBeVisible();
	},
});

/** One line of the work: its crumb is the file and the line, and it has one action. */
export const Part = meta.story({
	args: {
		path: {
			behind: [
				{ label: "Work", depth: 0 },
				{ label: "Review requests", depth: 1, personal: true },
				{ label: "#783", depth: 2, personal: true },
			],
			onClose: fn(),
		},
		current: "batch_writer.py:58",
		title: "src/ingest/batch_writer.py, line 58",
		description: undefined,
		step: undefined,
		actions: (
			<LevelActions
				tool={{
					...GITHUB,
					href: "https://github.example/tidewater-project/tidewater/pull/783/files#diff-batch-writer-R58",
				}}
			/>
		),
	},
	play: async () => {
		const panel = await settledDrawerPanel();
		await expect(screen.getByRole("dialog")).toHaveAccessibleName(
			"src/ingest/batch_writer.py, line 58",
		);
		await expect(within(panel).queryByRole("button", { name: /pull request$/u })).toBeNull();
	},
});

/** A long crumb gives way first. The actions and the neighbours keep their places. */
export const LongNames = meta.story({
	args: {
		path: {
			behind: [
				{ label: "Work", depth: 0 },
				{
					label: "Opened by somebody outside the team, in review for longer than 14 days",
					depth: 1,
					personal: true,
				},
			],
			onClose: fn(),
		},
		current: "duplicate-reading-window.integration.test.ts:1204",
		title: "src/ingest/replay/duplicate-reading-window.integration.test.ts, line 1204",
	},
	play: async () => {
		const panel = await settledDrawerPanel();
		await expectNoPanelOverflow(panel);
		await expect(within(panel).getByRole("link", { name: /^Open in GitHub/u })).toBeVisible();
	},
});

export const Phone = meta.story({
	globals: { viewport: { value: "phone390" } },
	play: async () => {
		const panel = await settledDrawerPanel();
		await expectNoPanelOverflow(panel);
		// The neighbours stay beside the path, and the tool's link stays as its mark.
		await expect(within(panel).getByRole("link", { name: "Next pull request" })).toBeVisible();
		await expect(within(panel).getByRole("link", { name: /^Open in GitHub/u })).toBeVisible();
	},
});
