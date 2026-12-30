import { CopyIcon, FileTextIcon, GitPullRequestIcon, MessagesSquareIcon } from "lucide-react";
import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import { DetailDrawerStack } from "@/components/patterns/details/drawer/DetailDrawerStack";
import { GroupPill } from "@/components/practice-vocabulary/GroupPill";
import { Button } from "@/components/ui/button";
import { DrawerBody, DrawerDescription, DrawerTitle } from "@/components/ui/drawer";
import { withPageBehind } from "@/stories/decorators";
import { expectSettledVisible, settledDrawerPanel } from "@/stories/overlay";
import { expectNoPanelOverflow } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";

import { DetailDrawerHeader } from "./DetailDrawerHeader";

const meta = preview.meta({
	component: DetailDrawerHeader,
	parameters: { docs: isolatedDocs, layout: "fullscreen" },
	decorators: [withPageBehind],
	args: {
		path: { behind: [{ depth: 0, label: "Practices" }], onClose: fn() },
		current: "Practice",
		children: (
			<div className="flex items-center gap-3">
				<GroupPill size="lg" slug="review-ready-work" name="Review-ready work" />
				<div className="min-w-0 flex-1 space-y-0.5">
					<DrawerTitle>Describe what changed and why</DrawerTitle>
					<DrawerDescription>Pull request</DrawerDescription>
				</div>
			</div>
		),
	},
	argTypes: {
		path: { control: false },
		step: { control: false },
		actions: { control: false },
		children: { control: false },
	},
	render: (args) => (
		<Stateful initial={[{ kind: "practice", id: "describe-what-and-why" }]}>
			{(stack, setStack) => (
				<DetailDrawerStack stack={stack} onClose={(depth) => setStack(stack.slice(0, depth))}>
					{() => (
						<>
							<DetailDrawerHeader
								{...args}
								path={{
									...args.path,
									onClose: (depth) => {
										args.path.onClose(depth);
										setStack(stack.slice(0, depth));
									},
								}}
							/>
							<DrawerBody>
								<p className="text-sm text-muted-foreground">
									Link the issue and explain how the change addresses it.
								</p>
							</DrawerBody>
						</>
					)}
				</DetailDrawerStack>
			)}
		</Stateful>
	),
});

export const TopLevel = meta.story({
	play: async () => {
		// At the top of a stack, dismissing returns to the page, so the control says Close.
		const close = await screen.findByRole("button", { name: "Close" });
		await expectSettledVisible(close);
		await expect(screen.queryByRole("button", { name: "Back" })).not.toBeInTheDocument();
		await userEvent.click(close);
		// The panel leaving is the claim; the page behind it belongs to the decorator, not to this
		// component.
		await waitFor(async () =>
			expect(document.querySelectorAll('[data-slot="drawer-content"]')).toHaveLength(0),
		);
	},
});

export const Nested = meta.story({
	args: { nested: true },
	play: async () => {
		// Below the top, dismissing returns to the drawer behind, so the control says Back.
		await expectSettledVisible(await screen.findByRole("button", { name: "Back" }));
		await expect(screen.queryByRole("button", { name: "Close" })).not.toBeInTheDocument();
	},
});

/** A row of a list: the neighbours and the actions stand at the end of the path row. */
export const StepAndActions = meta.story({
	args: {
		nested: true,
		path: {
			behind: [
				{ depth: 0, label: "Work" },
				{ depth: 1, label: "Review requested" },
			],
			onClose: fn(),
		},
		current: "#709",
		// The first row of the list: no row before it, and the control keeps its place.
		step: { noun: "pull request", next: <a href="#next" /> },
		actions: (
			<Button variant="ghost" size="icon-sm" aria-label="Copy link">
				<CopyIcon />
			</Button>
		),
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("button", { name: "Previous pull request" })).toBeDisabled();
		await expect(panel.getByRole("link", { name: "Next pull request" })).toBeVisible();
		await expect(panel.getByRole("button", { name: "Copy link" })).toBeVisible();
	},
});

const backTo = fn();
const TRAIL = [
	{
		label: "#709 docs(rfc): the offline queue stays in SQLite, with one writer",
		mark: <GitPullRequestIcon aria-hidden />,
		personal: true,
	},
	{
		label: "#783 Decide where the offline queue of a gauge lives",
		mark: <FileTextIcon aria-hidden />,
		personal: true,
	},
	{
		label: "Why do we keep the offline queue in SQLite?",
		mark: <MessagesSquareIcon aria-hidden />,
		personal: true,
	},
];

/**
 * Three links replaced the work on this level. The path still names the levels only. The way back
 * names the thing before, and the count opens the earlier ones, newest first.
 */
export const AfterStepsAcross = meta.story({
	args: {
		nested: true,
		path: {
			behind: [
				{ depth: 0, label: "Work" },
				{ depth: 1, label: "Merged, last 4 weeks" },
			],
			onClose: fn(),
			trail: { entries: TRAIL, onBackTo: backTo },
		},
		current: "Document",
	},
	play: async () => {
		const panel = await settledDrawerPanel();
		const header = within(panel);
		await expectNoPanelOverflow(panel);
		const back = header.getByRole("button", {
			name: "Back to Why do we keep the offline queue in SQLite?",
		});
		// One control has the shape of Back. The level itself closes with Close, also when nested.
		await expect(header.getByRole("button", { name: "Close" })).toBeVisible();
		await expect(header.queryByRole("button", { name: "Back" })).toBeNull();
		// The name of a person's work is not for the page tools.
		await expect(within(back).getByText(/^Why do we keep/u)).toHaveAttribute("data-agent-hidden");
		await userEvent.click(back);
		await expect(backTo).toHaveBeenLastCalledWith(2);

		await userEvent.click(header.getByRole("button", { name: "Show 3 previous views" }));
		const earlier = await screen.findAllByRole("menuitem");
		await expect(earlier.map((item) => item.textContent)).toEqual([
			TRAIL[2]?.label,
			TRAIL[1]?.label,
			TRAIL[0]?.label,
		]);
		await userEvent.click(earlier[2] ?? back);
		await expect(backTo).toHaveBeenLastCalledWith(0);
	},
});

/** After one step there is nothing earlier, so the way back has no count. */
export const AfterOneStepAcross = meta.story({
	args: {
		...AfterStepsAcross.input.args,
		path: {
			behind: [
				{ depth: 0, label: "Work" },
				{ depth: 1, label: "Merged, last 4 weeks" },
			],
			onClose: fn(),
			trail: { entries: TRAIL.slice(0, 1), onBackTo: backTo },
		},
		current: "#783",
	},
	play: async () => {
		const header = within(await settledDrawerPanel());
		await expect(header.getAllByRole("button", { name: /^Back to /u })).toHaveLength(1);
		await expect(header.getByRole("button", { name: /^Back to #709/u })).toBeVisible();
		await expect(header.getByRole("button", { name: "Close" })).toBeVisible();
		await expect(header.queryByRole("button", { name: "Back" })).toBeNull();
		await expect(header.queryByRole("button", { name: /previous views$/u })).toBeNull();
	},
});

/** On a phone the way back keeps its place as an icon and a count. The name is for a screen reader. */
export const PhoneAfterStepsAcross = meta.story({
	...AfterStepsAcross.input,
	globals: { viewport: { value: "phone390" } },
	play: async () => {
		const panel = await settledDrawerPanel();
		await expectNoPanelOverflow(panel);
		await expect(
			within(panel).getByRole("button", {
				name: "Back to Why do we keep the offline queue in SQLite?",
			}),
		).toBeVisible();
	},
});
