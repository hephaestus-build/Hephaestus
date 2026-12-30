import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { InlineLink } from "@/components/ui/inline-link";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";
import {
	AUTOMATED_PROJECT,
	NOTHING_YET,
	RESEARCH_GROUP,
	SEMINAR_TEAM,
} from "@/stories/work-overview-data";

import { WorkOverview } from "./WorkOverview";

const opened = fn();
const link = (target: string) => (
	<InlineLink
		tone="inherit"
		onClick={() => {
			opened(target);
		}}
	/>
);

/**
 * The first view of Work for a workspace, and the first block of a place. The stories show whole
 * pages with counts in the shape of real places: a research group with several tools, a repository
 * run mostly by automation, a seminar team in its second week.
 */
const meta = preview.meta({
	component: WorkOverview,
	tags: ["page"],
	parameters: { layout: "fullscreen" },
	decorators: [
		(Story) => (
			<PageLayout>
				<PageHeader title="Work" />
				<Story />
			</PageLayout>
		),
		withStandardPage,
	],
	args: {
		state: { status: "ready", overview: RESEARCH_GROUP },
		listLink: (query) => link(`list:${query}`),
		placeLink: (key) => link(`place:${key}`),
		personLink: (key) => link(`person:${key}`),
		itemLink: (id) => link(`item:${id}`),
	},
});

/** A research group: two GitHub organizations, a GitLab group, Slack and Outline. */
export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		opened.mockClear();
		await userEvent.click(canvas.getByRole("button", { name: "Review" }));
		await expect(opened).toHaveBeenCalledWith("list:lane=review");
	},
});

export const Dark = meta.story({ globals: { theme: "dark" } });

/** 333 merged in a week, reviews by automation, 222 issues without a reply: the far end of each scale. */
export const AutomatedProject = meta.story({
	args: { state: { status: "ready", overview: AUTOMATED_PROJECT } },
});

/** Too few changes for a typical time: the flow says how many, and no median. */
export const SeminarTeam = meta.story({
	args: { state: { status: "ready", overview: SEMINAR_TEAM } },
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText("Too few for a typical time").length).toBeGreaterThan(0);
	},
});

export const NothingYet = meta.story({
	args: { state: { status: "ready", overview: NOTHING_YET } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Nothing new")).toBeVisible();
	},
});

/** The same body as the first block of a place level: fewer rows, no year. */
export const InALevel = meta.story({
	args: { density: "level" },
	decorators: [
		(Story) => (
			<div className="max-w-3xl">
				<Story />
			</div>
		),
	],
});

export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });

export const ErrorState = meta.story({
	name: "Error",
	args: {
		state: {
			status: "error",
			error: new Error("Request failed"),
			onRetry: fn(),
			pending: false,
		},
	},
});
