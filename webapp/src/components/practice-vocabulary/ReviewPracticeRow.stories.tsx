import preview from "#.storybook/preview";
import { ItemGroup } from "@/components/ui/item";
import { ReviewPracticeRow } from "./ReviewPracticeRow";

const meta = preview.meta({
	component: ReviewPracticeRow,
	args: {
		name: "State how to verify the change",
		version: 4,
		state: { outcome: "NOT_MET" },
	},
	decorators: [
		(Story) => (
			<ItemGroup render={<ul />} variant="outline">
				<Story />
			</ItemGroup>
		),
	],
});

export const Result = meta.story({
	args: {
		children: <p className="px-4 pb-3">Reviewers cannot see how to check your change.</p>,
	},
});
export const Running = meta.story({ args: { state: { status: "RUNNING" } } });
export const Failed = meta.story({ args: { state: { status: "FAILED" } } });
export const NameOnly = meta.story({ args: { state: undefined, version: null } });
