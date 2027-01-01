import preview from "#.storybook/preview";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";
import { Alert } from "./Alert";

const meta = preview.meta({
	component: Alert,
	args: { level: "info", text: "This report is visible to everyone in #maps." },
	decorators: [sampleSurface],
	parameters: { layout: "padded", docs: partDocs("Alert") },
});
export const Default = meta.story();
export const Plain = meta.story({ args: { level: "default" } });
export const Warning = meta.story({
	args: { level: "warning", text: "The route has no saved stops." },
});
export const Failure = meta.story({
	args: { level: "error", text: "The map did not load. Reopen the map." },
});
export const Success = meta.story({ args: { level: "success", text: "All four stops match." } });
export const Reflow = meta.story({ globals: { viewport: { value: "reflow" } } });
