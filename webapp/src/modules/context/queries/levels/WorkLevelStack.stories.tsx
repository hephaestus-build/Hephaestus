import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import { detailStackKey } from "@/components/patterns/details/drawer/detail-stack";
import { DrawerBody } from "@/components/ui/drawer";
import { withPageBehind } from "@/stories/decorators";
import { settledDrawerPanel } from "@/stories/overlay";
import { GitHubIcon } from "@/stories/tool-marks";

import {
	itemLevel,
	listLevel,
	partLevel,
	personLevel,
	structureLevel,
	type WorkLevel,
} from "@/domain/items/levels/level-kinds";
import { LevelBar } from "./LevelBar";
import { type WorkLevelAt, WorkLevelStack } from "./WorkLevelStack";

const REQUESTS = listLevel("lane=review&who=me");
const TEAM = structureLevel("github.team.ingest");
const MEMBER = personLevel("p3");
const PULL_REQUEST = itemLevel("1131");
const THREAD = itemLevel("1128");
const LINE = partLevel("file:src/ingest/batch_writer.py:NEW:58");

const NAMES = new Map([
	[detailStackKey(REQUESTS), "Review requests"],
	[detailStackKey(TEAM), "ingest"],
	[detailStackKey(MEMBER), "Nomvula Khoza-Bergström"],
	[detailStackKey(PULL_REQUEST), "#783"],
	[detailStackKey(THREAD), "The pier gauges show every reading twice"],
	[detailStackKey(LINE), "batch_writer.py:58"],
]);
const labelOf = (level: WorkLevel) => NAMES.get(detailStackKey(level)) ?? level.id;

/** Every kind gets the path row and one line, so that a story shows the host and nothing else. */
function plainLevel(entry: WorkLevel, at: WorkLevelAt) {
	return (
		<>
			<LevelBar nested={at.nested} path={at.path} current={labelOf(entry)} title={labelOf(entry)} />
			<DrawerBody>
				<p className="text-sm text-muted-foreground">
					The header and the body of {labelOf(entry)} stand here.
				</p>
			</DrawerBody>
		</>
	);
}

const meta = preview.meta({
	component: WorkLevelStack,
	parameters: { docs: isolatedDocs, layout: "fullscreen" },
	decorators: [withPageBehind],
	args: {
		stack: [REQUESTS],
		onClose: fn(),
		pageLabel: "Work",
		labelOf,
		levels: {
			list: plainLevel,
			structure: plainLevel,
			person: plainLevel,
			item: plainLevel,
			part: plainLevel,
		},
	},
	argTypes: {
		stack: { control: false },
		labelOf: { control: false },
		levels: { control: false },
		trail: { control: false },
		footer: { control: false },
	},
});

/** One level over the page: its path names the page, and Close closes down to it. */
export const OneLevel = meta.story({
	play: async ({ args }) => {
		const front = within(await settledDrawerPanel());
		await expect(front.getByRole("list", { name: "Path" })).toHaveTextContent(
			/Work.*Review requests$/u,
		);
		await userEvent.click(front.getByRole("button", { name: "Close" }));
		// The stack reports the close when the level has left.
		await waitFor(async () => {
			await expect(args.onClose).toHaveBeenCalledWith(0);
		});
	},
});

/**
 * The deepest stack: a team, a person in it, their work and one line of it. The path of the level
 * in front names each level behind it, and a crumb closes down to its level.
 */
export const FourLevels = meta.story({
	args: { stack: [TEAM, MEMBER, PULL_REQUEST, LINE] },
	play: async ({ args }) => {
		const front = within(await settledDrawerPanel());
		const path = within(front.getByRole("list", { name: "Path" }));
		const crumbs = path.getAllByRole("button");
		await expect(crumbs.map((crumb) => crumb.textContent)).toEqual([
			"Work",
			"ingest",
			"Nomvula Khoza-Bergström",
			"#783",
		]);
		// A team is not a person's work, so its crumb stays readable. The person's does not.
		await expect(crumbs[1]?.closest("[data-agent-hidden]")).toBeNull();
		await expect(crumbs[2]?.closest("[data-agent-hidden]")).not.toBeNull();
		await userEvent.click(path.getByRole("button", { name: "Nomvula Khoza-Bergström" }));
		await waitFor(async () => {
			await expect(args.onClose).toHaveBeenCalledWith(2);
		});
	},
});

/**
 * Links replaced the work in front twice. The path is as long as before. The row has one control
 * with the shape of Back, which names what stood here last, and the level closes with Close.
 */
export const AfterStepsAcross = meta.story({
	args: {
		stack: [REQUESTS, THREAD],
		trail: [
			{ label: "#783", mark: <GitHubIcon aria-hidden />, personal: true },
			{ label: "#782", mark: <GitHubIcon aria-hidden />, personal: true },
		],
		onBackTo: fn(),
	},
	play: async ({ args }) => {
		const front = within(await settledDrawerPanel());
		await expect(front.getAllByRole("button", { name: /^Back to /u })).toHaveLength(1);
		await expect(front.getByRole("button", { name: "Close" })).toBeVisible();
		await expect(front.queryByRole("button", { name: "Back" })).toBeNull();
		await userEvent.click(front.getByRole("button", { name: "Back to #782" }));
		await expect(args.onBackTo).toHaveBeenCalledWith(1);
		await userEvent.click(front.getByRole("button", { name: "Show 2 previous views" }));
		await userEvent.click(await screen.findByRole("menuitem", { name: "#783" }));
		await expect(args.onBackTo).toHaveBeenCalledWith(0);
	},
});

/**
 * A page that does not render a kind opens the levels before it and stops, so that no empty drawer
 * stands over them.
 */
export const KindWithNoRenderer = meta.story({
	args: { stack: [MEMBER, PULL_REQUEST], levels: { person: plainLevel } },
	play: async () => {
		const front = within(await settledDrawerPanel());
		await expect(front.getByRole("list", { name: "Path" })).toHaveTextContent(
			/Work.*Nomvula Khoza-Bergström$/u,
		);
	},
});

/** On a phone the path is the current name alone. A menu holds the levels behind it. */
export const Phone = meta.story({
	...FourLevels.input,
	globals: { viewport: { value: "phone390" } },
	play: async ({ args }) => {
		const panel = await settledDrawerPanel();
		const path = within(within(panel).getByRole("list", { name: "Path" }));
		await expect(path.queryByRole("button", { name: "Work" })).toBeNull();
		await expect(panel.scrollWidth).toBeLessThanOrEqual(panel.clientWidth);
		await userEvent.click(path.getByRole("button", { name: "Show full path" }));
		await userEvent.click(await screen.findByRole("menuitem", { name: "ingest" }));
		await waitFor(async () => {
			await expect(args.onClose).toHaveBeenCalledWith(1);
		});
	},
});
