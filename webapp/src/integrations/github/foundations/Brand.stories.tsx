import preview from "#.storybook/preview";
import { Brand } from "./Brand";

/** Use the GitHub logo to identify the integration and an Octicon to identify the work. */
const meta = preview.meta({ component: Brand, parameters: { layout: "padded" } });
export const Default = meta.story();
