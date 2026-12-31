import preview from "#.storybook/preview";
import type { Register } from "@/integrations/define-integration";
import { GitHubDiff } from "@/integrations/github/components/Diff";
import { NativeEvidence } from "@/integrations/github/components/Preview";
import * as f from "@/integrations/github/foundations/fixtures";

const diffExample = (r: Register) => <GitHubDiff diff={f.diff} register={r} />;

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Compare the old and new lines in a patch. */
export const Default = meta.story({ render: () => diffExample("native") });
export const Split = meta.story({
	render: () => (
		<GitHubDiff
			layout="split"

			diff={{ ...f.diff, selection: { side: "OLD", startLine: 42, endLine: 42 }, thread: f.thread }}
		/>
	),
});
export const WordChanges = meta.story({
	render: () => (
		<GitHubDiff
			diff={{
				location: "guide.md",
				text: "-The service day starts at midnight.\n+The service day starts at 03:00.",
			}}
		/>
	),
});
export const SelectedLines = meta.story({
	render: () => (
		<GitHubDiff diff={{ ...f.diff, selection: { side: "NEW", startLine: 41, endLine: 42 } }} />
	),
});
export const Excerpt = meta.story({
	render: () => (
		<NativeEvidence
			to={f.previewData.to}
			facts={{ evidence: { kind: "diff", text: f.diff.text, location: f.diff.location } }}
		/>
	),
});
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => diffExample("compact"),
});
