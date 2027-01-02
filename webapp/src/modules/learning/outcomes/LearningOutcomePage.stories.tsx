import { PlusIcon } from "lucide-react";
import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";

import { exampleEntry } from "@/modules/learning/entry/learning-examples";
import { storyBack, storyEntryLink } from "@/modules/learning/entry/learning-story";
import { LearningOutcomePage } from "./LearningOutcomePage";

const meta = preview.meta({
	component: LearningOutcomePage,
	parameters: { layout: "fullscreen", chromatic: { viewports: [390, 1440] } },
	decorators: [withStandardPage],
	tags: ["page"],
	args: {
		back: storyBack,
		state: { status: "ready", entry: exampleEntry("choose-the-cases-that-would-find-a-mistake") },
		entryLink: storyEntryLink,
		focus: (
			<Button variant="outline">
				<PlusIcon aria-hidden data-icon="inline-start" />
				Add to focus
			</Button>
		),
	},
	argTypes: { state: { control: false } },
});

/** From what someone wants to learn to what they can try today, and what helps. */
export const LearningOutcome = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Testing your changes" })).toHaveAttribute(
			"href",
			"#testing-discipline",
		);
		await expect(
			within(canvas.getByRole("region", { name: "Try this" })).getByRole("link", {
				name: /^List five inputs before you write a test.*15 min$/u,
			}),
		).toBeVisible();
		const help = within(canvas.getByRole("region", { name: "What helps" }));
		await expect(help.getAllByRole("listitem")).toHaveLength(3);
		await expect(
			help.getByRole("link", { name: /^How to choose test cases.*Guide · On the web$/u }),
		).toBeVisible();
	},
});

/** An outcome of two competencies names both. */
export const InTwoCompetencies = meta.story({
	args: { state: { status: "ready", entry: exampleEntry("narrow-a-bug-down-to-its-cause") } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/^Part of/u)).toHaveTextContent(
			"Part of Testing your changes, Handling failure well",
		);
	},
});

/** A competency shows its learning outcomes first, then what helps with it as a whole. */
export const Competency = meta.story({
	args: { state: { status: "ready", entry: exampleEntry("testing-discipline") } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { level: 1, name: "Testing your changes" }),
		).toBeVisible();
		await expect(
			canvas.getAllByRole("heading", { level: 2 }).map((heading) => heading.textContent),
		).toStrictEqual(["What you can learn", "What helps"]);
	},
});

/** What Reviews say about the reader's own work has a place between the help and the end. */
export const WithEvidence = meta.story({
	args: {
		evidence: <p className="text-sm text-muted-foreground">Your Checks, from Reviews.</p>,
	},
});

export const NothingHelpsYet = meta.story({
	args: {
		state: {
			status: "ready",
			entry: { ...exampleEntry("find-why-a-test-fails-only-sometimes"), helpedBy: [] },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Nothing to try here yet")).toBeVisible();
		await expect(canvas.queryByRole("region", { name: "Try this" })).toBeNull();
	},
});

/** An earlier Check or a goal can still name it. */
export const Archived = meta.story({
	args: {
		state: {
			status: "ready",
			entry: {
				...exampleEntry("choose-the-cases-that-would-find-a-mistake"),
				state: "ARCHIVED",
			},
		},
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });

export const LoadError = meta.story({
	args: {
		state: { status: "error", error: new Error("offline"), pending: false, onRetry: fn() },
	},
});

/** The address names nothing that the reader can open. */
export const NotFound = meta.story({
	args: { state: { status: "ready" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not find this")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Add to focus" })).toBeNull();
	},
});

const longName = "Explain what a change does to everyone who depends on it, now and later ".repeat(
	2,
);

export const LongTextOnAPhone = meta.story({
	args: {
		state: {
			status: "ready",
			entry: {
				...exampleEntry("testing-discipline"),
				name: longName,
				summary: `${longName} `.repeat(3),
			},
		},
	},
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});

export const Dark = meta.story({ globals: { theme: "dark" } });
