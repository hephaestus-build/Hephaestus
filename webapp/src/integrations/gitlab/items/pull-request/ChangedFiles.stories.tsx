import preview from "#.storybook/preview";
import { GuideSample } from "@/integrations/gitlab/foundations/Lifecycle/GuideSample";
import { GitLabChangedFiles } from "./ChangedFiles";

// Compare two versions and see which files were viewed.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({ render: () => <GuideSample id="GL-186" /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => <GuideSample id="GL-186" register="compact" />,
});

export const Empty = meta.story({
	render: () => <GitLabChangedFiles files={[]} head="cc784f29" base="bb73e222" register="native" />,
});
export const RenameAndDeletion = meta.story({
	render: () => (
		<GitLabChangedFiles
			head="cc784f29"
			base="bb73e222"
			register="native"
			files={[
				{
					path: "src/search/query.ts",
					from: "src/legacy/query.ts",
					kind: "renamed",
					viewed: false,
				},
				{ path: "src/legacy/factory.ts", kind: "deleted", viewed: true, deletions: 21 },
			]}
		/>
	),
});
