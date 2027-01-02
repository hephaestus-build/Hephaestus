import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { capturedAt } from "@/integrations/figma/foundations/fixtures";
import { CaptureNote } from "./CaptureNote";

const meta = preview.meta({
	component: CaptureNote,
	parameters: { layout: "padded" },
	decorators: [caption("CaptureNote")],
	args: { at: capturedAt, omissions: "The selection omits stamps and other sections." },
});
export const Default = meta.story({});
export const UnknownTime = meta.story({ args: { at: undefined } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
