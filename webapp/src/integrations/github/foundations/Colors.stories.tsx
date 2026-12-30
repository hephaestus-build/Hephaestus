import preview from "#.storybook/preview";
import { Colors } from "./Colors";

/** Use Primer color roles for surfaces, text, focus and changes to code. */
const meta = preview.meta({ component: Colors, parameters: { layout: "padded" } });
export const Default = meta.story();
