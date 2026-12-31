import preview from "#.storybook/preview";
import type { Register } from "@/integrations/define-integration";
import { GitLabNote } from "@/integrations/gitlab/components/Note";
import * as x from "@/integrations/gitlab/foundations/fixtures";

const commentExample = (r: Register) => (
	<GitLabNote
		note={{
			...x.reply,
			edited: "50 minutes ago",
			reactions: [
				{ name: "thumbsup", count: 2 },
				{ name: "thumbsdown", count: 0 },
				{ name: "🎉", count: 1 },
			],
		}}
		register={r}
	/>
);

// Read an edited comment with its author and reactions.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({ render: () => commentExample("native") });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => commentExample("compact"),
});
export const Pending = meta.story({
	render: () => (
		<GitLabNote
			note={{
				...x.comment,
				location: x.diff.location,
				selection: x.diff.selection,
				pending: true,
			}}
			register="native"
		/>
	),
});
export const Preview = meta.story({
	render: () => (
		<GitLabNote
			note={{
				author: { name: "Hephaestus", handle: "hephaestus", type: "bot" },
				location: "src/search/query.ts · +41",
				text: "The test covers a leading space. Does a trailing space also produce an empty term?",
			}}
			register="native"
		/>
	),
});
