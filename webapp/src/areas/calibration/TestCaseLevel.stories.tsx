import { expect, fn, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import { DetailDrawerStack } from "@/components/patterns/details/drawer/DetailDrawerStack";
import { Button } from "@/components/ui/button";
import { withPageBehind } from "@/stories/decorators";
import { settledDrawerPanel } from "@/stories/overlay";
import { Stateful } from "@/stories/stateful";

import { TestCaseLevel } from "./TestCaseLevel";
import { TEST_LEVEL_KIND } from "./workflow-tests";

// The level has no page of its own, so every story mounts a real drawer over a real page.
const meta = preview.meta({
	component: TestCaseLevel,
	parameters: { docs: isolatedDocs, layout: "fullscreen" },
	decorators: [withPageBehind],
	args: {
		nested: false,
		path: { behind: [{ label: "Test cases", depth: 0 }], onClose: fn() },
		testCase: "Add retry to the sync job #412",
		practice: "Describe what and why",
		description: "Saved 3 days ago",
		formKey: "case-1~describe-what-and-why~2",
		form: {
			answer: {
				expected: "NOT_MET",
				reason: "The description repeats the title and gives no reason.",
			},
			sharedWithAdmins: true,
			onSave: fn(),
		},
		version: "Version 4",
		comparing: true,
		results: [
			{
				id: "work",
				reading: "NOW_WRONG",
				inUse: {
					running: false,
					incomplete: false,
					outcome: "NOT_MET",
					summary: "The description says what changed. It does not say why.",
					open: <Button variant="link">Open run</Button>,
				},
				tested: {
					running: false,
					incomplete: false,
					outcome: "MET",
					summary: "The description names the change and its reason.",
					open: <Button variant="link">Open run</Button>,
				},
			},
		],
		remove: <Button variant="outline">Delete test case</Button>,
	},
	argTypes: { path: { control: false } },
	render: (args) => (
		<Stateful initial={[{ kind: TEST_LEVEL_KIND, id: "case-1~describe-what-and-why" }]}>
			{(stack, setStack) => (
				<DetailDrawerStack stack={stack} onClose={(depth) => setStack(stack.slice(0, depth))}>
					{(_entry, level) => (
						<TestCaseLevel
							{...args}
							nested={level.nested}
							path={{
								behind: args.path.behind,
								onClose: (depth) => setStack(stack.slice(0, depth)),
							}}
						/>
					)}
				</DetailDrawerStack>
			)}
		</Stateful>
	),
	tags: ["drawer-level"],
});

export const Compared = meta.story({
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(
			panel.getByRole("heading", { name: "Add retry to the sync job #412" }),
		).toBeVisible();
		await expect(panel.getByText("Now wrong")).toBeVisible();
	},
});

/** A result about people has one entry for each person. */
export const AboutPeople = meta.story({
	args: {
		practice: "Test the change",
		results: [
			{
				id: "ada",
				about: "Author · Ada Lovelace",
				reading: "NOW_RIGHT",
				inUse: { running: false, incomplete: false, outcome: "MET" },
				tested: {
					running: false,
					incomplete: false,
					outcome: "NOT_MET",
					summary: "The new cache path has no test.",
				},
			},
			{
				id: "grace",
				about: "Reviewer · Grace Hopper",
				reading: "STILL_RIGHT",
				inUse: { running: false, incomplete: false, outcome: "MET" },
				tested: { running: false, incomplete: false, outcome: "MET" },
			},
		],
	},
});

export const NotRunYet = meta.story({ args: { results: [] } });

export const Conflict = meta.story({
	args: {
		form: {
			answer: {
				expected: "NOT_MET",
				reason: "The description repeats the title and gives no reason.",
			},
			conflict: { expected: "MET", reason: "The linked issue gives the reason." },
			sharedWithAdmins: true,
			onSave: fn(),
			onUseTheirs: fn(),
		},
	},
});

export const WithLimitations = meta.story({
	args: { limitations: ["2 files were too large to save.", "The discussion was not saved."] },
});

export const NarrowViewport = meta.story({ globals: { viewport: { value: "reflow" } } });
