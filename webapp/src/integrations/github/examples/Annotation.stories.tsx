import { cn } from "cn";
import preview from "#.storybook/preview";
import { GitHubAnnotation, GitHubDiff } from "@/integrations/github/components/Diff";
import { annotation } from "@/integrations/github/foundations/fixtures";
import * as f from "@/integrations/github/foundations/fixtures";
import s from "@/integrations/github/foundations/Primer.module.css";

const annotationExample = () => (
	<div className={cn(s.base, s.stack)}>
		<GitHubAnnotation annotation={annotation} />
		<GitHubAnnotation
			annotation={{
				...annotation,
				level: "WARNING",
				message: "This case uses the local time zone.",
			}}
		/>
		<GitHubAnnotation
			annotation={{
				...annotation,
				level: "NOTICE",
				message: "This path also runs when the clock changes.",
			}}
		/>
	</div>
);

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Show the line and message reported by a check. */
export const Default = meta.story({ render: () => annotationExample() });
export const WithPatch = meta.story({
	render: () => (
		<GitHubDiff
			diff={{
				...f.diff,
				annotation: {
					level: "FAILURE",
					check: f.failing[1].name,
					line: 42,
					message: "The 03:00 sailing belongs to Tuesday. Received Monday instead.",
				},
			}}
		/>
	),
});
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => annotationExample(),
});
