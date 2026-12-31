import preview from "#.storybook/preview";
import type { Register } from "@/integrations/define-integration";
import { GitHubLog } from "@/integrations/github/components/Diff";
import { NativeEvidence } from "@/integrations/github/components/Preview";
import * as f from "@/integrations/github/foundations/fixtures";

const logExample = (r: Register) => <GitHubLog log={f.log} register={r} />;

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Read numbered log output around a failure. */
export const Default = meta.story({ render: () => logExample("native") });
export const Excerpt = meta.story({
	render: () => (
		<NativeEvidence
			to={f.previewData.to}
			facts={{ evidence: { kind: "log", text: f.log.text, location: f.log.location } }}
		/>
	),
});
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => logExample("compact"),
});
