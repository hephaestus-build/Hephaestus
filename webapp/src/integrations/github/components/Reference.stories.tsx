import { ArrowRightIcon } from "@primer/octicons-react";
import { cn } from "cn";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import type { Register } from "@/integrations/define-integration";
import * as f from "@/integrations/github/foundations/fixtures";
import { ItemReference } from "@/integrations/items/ItemReference";
import { expectNoPageOverflow } from "@/stories/reflow";
import { GitHubReference } from "./Reference";
import { referenceExample } from "./reference-fixtures";
import s from "@/integrations/github/foundations/Primer.module.css";

const crossRepositoryExample = (r: Register) => (
	<GitHubReference place={{ kind: "number", number: 324, repository: f.repository }} register={r} />
);

/** Use a short link to identify a pull request in a sentence. */
const meta = preview.meta({
	component: ItemReference,
	args: referenceExample("short"),
	argTypes: { level: { control: false } },
	parameters: { layout: "padded" },
	render: (args) => (
		<div className="mx-auto max-w-2xl min-w-0 text-sm wrap-anywhere">
			See <ItemReference {...args} /> for the last stop on this route.
		</div>
	),
});
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link")).toHaveAttribute(
			"href",
			"https://git.example.org/atlas/web/pull/18",
		);
	},
});
export const Light = meta.story({ globals: { theme: "light" } });
export const Dark = meta.story({ globals: { theme: "dark" } });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
export const CrossRepository = meta.story({
	render: () => crossRepositoryExample("native"),
});
export const LocalNumber = meta.story({
	render: () => (
		<div className="grid gap-6">
			<GitHubReference place={{ kind: "number", number: 317 }} />
			<GitHubReference place={{ kind: "number", number: 324 }} />
		</div>
	),
});
export const Commit = meta.story({
	render: () => (
		<div className="grid gap-6">
			<GitHubReference place={{ kind: "commit", sha: "8e9176a" }} />
			<GitHubReference place={{ kind: "commit", repository: f.repository, sha: "8e9176a" }} />
		</div>
	),
});
export const Repository = meta.story({
	render: () => (
		<div className="grid gap-6">
			<GitHubReference place={{ kind: "repository", name: f.repository }} />
			<GitHubReference
				place={{ kind: "repository", name: f.repository, host: "git.harbor.example" }}
			/>
		</div>
	),
});
export const BranchAndTag = meta.story({
	render: () => (
		<div className="grid gap-6">
			<GitHubReference place={{ kind: "branch", name: f.pull.head }} />
			<GitHubReference place={{ kind: "tag", name: "v2.8.0" }} />
		</div>
	),
});

export const Lines = meta.story({
	render: () => (
		<div className="grid gap-6">
			<GitHubReference
				place={{ kind: "lines", path: "src/service-day.ts", start: 40, end: 42, commit: "a53d2b1" }}
			/>
			<GitHubReference
				href="https://git.harbor.example/harbor-notes/timetable/blob/a53d2b1/src/service-day.ts#L42"
				place={{ kind: "lines", path: "src/service-day.ts", start: 42, commit: "a53d2b1" }}
			/>
		</div>
	),
});
export const Ambiguous = meta.story({
	render: () => (
		<GitHubReference
			place={{ kind: "ambiguous", number: 324, repositories: [f.repository, "harbor-notes/board"] }}
		/>
	),
});
export const Unavailable = meta.story({
	render: () => <GitHubReference place={{ kind: "unavailable" }} />,
});
export const Deleted = meta.story({
	render: () => <GitHubReference place={{ kind: "deleted" }} />,
});
export const RelatedWork = meta.story({
	render: () => (
		<div className={cn(s.base, s.group)}>
			<GitHubReference place={{ kind: "number", number: 324 }} />
			<ArrowRightIcon />
			Fixes <GitHubReference place={{ kind: "number", number: 317 }} />
		</div>
	),
});
export const Compact = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => crossRepositoryExample("compact"),
});
export const UnavailableReference = meta.story({
	render: () => (
		<GitHubReference place={{ kind: "unavailable" }} href="https://git.harbor.example/private" />
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Reference unavailable")).toBeVisible();
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});
