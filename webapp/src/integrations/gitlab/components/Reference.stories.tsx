import preview from "#.storybook/preview";
import type { Register } from "@/integrations/define-integration";
import { GitLabReference, type Reference } from "@/integrations/gitlab/components/Reference";
import * as x from "@/integrations/gitlab/foundations/fixtures";
import { referenceExample } from "@/integrations/gitlab/foundations/reference-fixtures";
import { ItemReference } from "@/integrations/items/ItemReference";

const first = { kind: "mergeRequest", iid: x.change.iid } satisfies Reference;

const issue = { kind: "issue", iid: x.issue.iid } satisfies Reference;

const epic = { kind: "epic", iid: x.goal.iid } satisfies Reference;

const patch = { kind: "commit", sha: x.sha } satisfies Reference;

const mergeRequestExample = (r: Register) => <GitLabReference value={first} register={r} />;

/** Use a short GitLab reference in a sentence when the project is clear. */
const meta = preview.meta({
	component: ItemReference,
	args: referenceExample("short"),
	parameters: { layout: "padded" },
	render: (args) => <ItemReference {...args} />,
});
export const Default = meta.story();
export const Light = meta.story({ globals: { theme: "light" } });
export const Dark = meta.story({ globals: { theme: "dark" } });
export const Phone = meta.story({ globals: { viewport: { value: "reflow" } } });

export const MergeRequest = meta.story({ render: () => mergeRequestExample("native") });
export const MergeRequestPhone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => mergeRequestExample("native"),
});
export const Issue = meta.story({
	render: () => <GitLabReference value={issue} register="native" />,
});
export const Epic = meta.story({
	render: () => <GitLabReference value={epic} register="native" />,
});
export const Project = meta.story({
	render: () => <GitLabReference value={{ ...first, path: x.path }} register="native" />,
});
export const Commit = meta.story({
	render: () => <GitLabReference value={patch} register="native" />,
});
export const Group = meta.story({
	render: () => <GitLabReference value={{ ...epic, path: "harbor" }} register="native" />,
});
export const Mention = meta.story({
	render: () => (
		<GitLabReference value={{ kind: "mention", name: x.nia.handle }} register="native" />
	),
});
export const Label = meta.story({
	render: () => (
		<GitLabReference value={{ kind: "label", name: x.priority.name }} register="native" />
	),
});
export const Milestone = meta.story({
	render: () => (
		<GitLabReference value={{ kind: "milestone", name: x.milestone }} register="native" />
	),
});
export const Iteration = meta.story({
	render: () => (
		<GitLabReference value={{ kind: "iteration", name: x.iteration }} register="native" />
	),
});
export const Snippet = meta.story({
	render: () => (
		<GitLabReference value={{ kind: "snippet", iid: 15, path: x.path }} register="native" />
	),
});
export const Ambiguous = meta.story({
	render: () => <GitLabReference value={{ kind: "ambiguous", text: "#87" }} register="native" />,
});
export const Unavailable = meta.story({
	render: () => <GitLabReference value={{ kind: "unavailable" }} register="native" />,
});
export const Removed = meta.story({
	render: () => <GitLabReference value={{ kind: "removed" }} register="native" />,
});
