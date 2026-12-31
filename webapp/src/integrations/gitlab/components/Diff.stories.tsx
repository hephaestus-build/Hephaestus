import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import type { Register } from "@/integrations/define-integration";
import { GitLabDiff } from "@/integrations/gitlab/components/Diff";
import { GitLabEvidence } from "@/integrations/gitlab/components/Preview";
import * as x from "@/integrations/gitlab/foundations/fixtures";

const diffExample = (r: Register) => <GitLabDiff diff={x.diff} register={r} />;

// Inspect a hunk and locate the selected line.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({ render: () => diffExample("native") });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => diffExample("compact"),
});
export const OldLine = meta.story({
	render: () => (
		<GitLabDiff
			diff={{ ...x.diff, selection: { side: "OLD", startLine: 41, endLine: 41 } }}
			register="native"
		/>
	),
});
export const Range = meta.story({
	render: () => (
		<GitLabEvidence
			register="native"
			to={x.evidence.to}
			facts={{
				...x.evidence.facts,
				evidence: { kind: "comment", diff: x.testDiff, text: x.trailingComment.text },
			}}
		/>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("img", { name: "New lines 18 to 21" })).toBeVisible();
		await expect(canvas.getByText("Could we also cover a trailing space?")).toBeVisible();
	},
});
export const Conflict = meta.story({
	render: () => (
		<GitLabDiff
			register="native"
			diff={{
				location: x.diff.location,
				text: '<<<<<<< 87-quoted-search\n  return tokenize(query)\n=======\n  return query.trim().split(" ")\n>>>>>>> main',
			}}
		/>
	),
});
export const CodeOwners = meta.story({
	render: () => (
		<GitLabDiff
			register="native"
			diff={{ location: ".gitlab/CODEOWNERS", text: "[Search]\n/src/search/ @harbor/search" }}
		/>
	),
});
