import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import * as d from "@/integrations/outline/foundations/fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { CommentDrawer } from "./CommentDrawer";
import { Comments, CommentDraft } from "./CommentThread";

const meta = preview.meta({
	component: Comments,
	args: examples.Comment,
	decorators: [
		(Story) => (
			<PartStage name="Comment">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const FocusedReply = meta.story({ args: { threads: [d.answer], reply: d.focusedReply } });
export const Recent = meta.story({ args: { filter: "Most recent" } });
export const Resolved = meta.story({ args: { filter: "Resolved" } });
export const NoComments = meta.story({ args: { threads: [] } });
export const NoResolved = meta.story({ args: { threads: [d.question], filter: "Resolved" } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });

export const SelectionDraft = meta.story({
	render: () => <CommentDraft {...examples.CommentDraft} />,
});
export const Page = meta.story({
	render: () => <CommentDraft {...examples.CommentDraft} anchor={undefined} />,
});
export const Reply = meta.story({
	render: () => <CommentDraft {...examples.CommentDraft} mode="reply" anchor={undefined} />,
});
export const DraftOnPhone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => <CommentDraft {...examples.CommentDraft} />,
});
export const Drawer = meta.story({
	args: examples.CommentDrawer,
	render: ({ threads }) => <CommentDrawer threads={threads} />,
});
export const ResolvedDrawer = meta.story({
	args: { threads: [d.finalThread] },
	render: ({ threads }) => <CommentDrawer threads={threads} resolved />,
});
export const EmptyDrawer = meta.story({
	args: { threads: [] },
	render: ({ threads }) => <CommentDrawer threads={threads} />,
});
export const DrawerOnPhone = meta.story({
	args: examples.CommentDrawer,
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: ({ threads }) => <CommentDrawer threads={threads} />,
});
