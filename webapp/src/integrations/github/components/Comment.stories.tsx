import preview from "#.storybook/preview";
import type { Register } from "@/integrations/define-integration";
import { GitHubComment } from "@/integrations/github/components/Comment";
import * as f from "@/integrations/github/foundations/fixtures";

const commentExample = (r: Register) => <GitHubComment register={r} comment={f.comment} />;

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Read a comment with the author, edit marker and reactions. */
export const Default = meta.story({ render: () => commentExample("native") });
export const Comment = meta.story({ render: () => <GitHubComment comment={f.comment} /> });
export const Excerpt = meta.story({
	render: () => (
		<GitHubComment
			comment={{
				author: { kind: "bot", login: "Hephaestus" },
				when: "just now",
				body: "At 03:00 the new service day starts. The comparison still sends that trip to yesterday.\n\nCheck the exact boundary as well as a trip on either side.",
			}}
		/>
	),
});
export const MissingDescription = meta.story({
	render: () => <GitHubComment comment={{ author: f.author, when: "yesterday", body: "" }} />,
});
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => commentExample("compact"),
});
