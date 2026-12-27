import { expect, fn, screen, userEvent, waitFor } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import { DetailDrawerStack } from "@/components/patterns/details/drawer/DetailDrawerStack";
import { GroupPill } from "@/components/practice-vocabulary/GroupPill";
import { DrawerBody, DrawerDescription, DrawerTitle } from "@/components/ui/drawer";
import { withPageBehind } from "@/stories/decorators";
import { expectSettledVisible } from "@/stories/overlay";
import { Stateful } from "@/stories/stateful";

import { DetailDrawerHeader } from "./DetailDrawerHeader";

const meta = preview.meta({
	component: DetailDrawerHeader,
	parameters: { docs: isolatedDocs, layout: "fullscreen" },
	decorators: [withPageBehind],
	args: {
		path: { behind: [{ depth: 0, label: "Practice profile" }], onClose: fn() },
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
	argTypes: { path: { control: false }, children: { control: false } },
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
