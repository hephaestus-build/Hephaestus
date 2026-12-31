import preview from "#.storybook/preview";
import { capturedAt, reviewRequest } from "@/integrations/figma/foundations/fixtures";
import { Timestamp } from "./Timestamp";

const meta = preview.meta({
	component: Timestamp,
	parameters: { layout: "padded" },
	args: { at: capturedAt },
});
export const Default = meta.story({});
export const Earlier = meta.story({ args: { at: reviewRequest.requestedAt } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
