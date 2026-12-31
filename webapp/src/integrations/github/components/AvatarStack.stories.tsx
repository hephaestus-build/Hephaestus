import preview from "#.storybook/preview";
import type { Register } from "@/integrations/define-integration";
import { GitHubAvatars } from "@/integrations/github/components/Identity";
import * as f from "@/integrations/github/foundations/fixtures";

const avatarStackExample = (r: Register) => (
	<GitHubAvatars actors={[f.author, f.reviewer, f.maintainer]} register={r} />
);

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Show several participants together. */
export const Default = meta.story({ render: () => avatarStackExample("native") });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => avatarStackExample("compact"),
});
