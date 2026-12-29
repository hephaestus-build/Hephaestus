import preview from "#.storybook/preview";
import { Colors } from "./Colors";

const meta = preview.meta({ component: Colors });
export const Default = meta.story();
export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
