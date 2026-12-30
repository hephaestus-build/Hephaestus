import preview from "#.storybook/preview";
import { Typography } from "./Typography";

const meta = preview.meta({ component: Typography });
export const Default = meta.story();
export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
