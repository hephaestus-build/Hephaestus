import preview from "#.storybook/preview";
import { Typography } from "./Typography";

/** Use the system font for conversation and monospace for code, branches and commit IDs. */
const meta = preview.meta({ component: Typography, parameters: { layout: "padded" } });
export const Default = meta.story();
