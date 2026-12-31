import preview from "#.storybook/preview";
import type { Register } from "@/integrations/define-integration";
import { Label as IssueLabel } from "@/integrations/gitlab/components/Label";
import * as x from "@/integrations/gitlab/foundations/fixtures";

const labelExample = (r: Register) => <IssueLabel register={r} label={x.priority} />;

// Read the scope and value of a label together.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({ render: () => labelExample("native") });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => labelExample("native"),
});
export const Unscoped = meta.story({
	render: () => <IssueLabel register="native" label={x.help} />,
});
export const Workflow = meta.story({
	render: () => <IssueLabel register="native" label={x.reviewing} />,
});
export const Type = meta.story({ render: () => <IssueLabel register="native" label={x.bug} /> });
