import preview from "#.storybook/preview";
import {withStandardPage} from "@/stories/decorators";
import {expect} from "storybook/test";
import {ReviewFlow} from "./ReviewFlow";
import {loads} from "./review-flow-fixtures";
const meta=preview.meta({component:ReviewFlow,decorators:[withStandardPage],args:{workspaceSlug:"orbit",queue:loads.healthy}});
/** Hourly requests and completions use the same scale. Current stage counts sit beside them. */
export const KeepingUp=meta.story({});
export const Recovering=meta.story({args:{queue:loads.wave}});
export const Draining=meta.story({args:{queue:loads.draining}});
export const Stalled=meta.story({args:{queue:loads.stalled},play:async({canvas})=>{await expect(canvas.getByText("No reviews finished in two hours")).toBeVisible();}});
export const RepeatedTimeouts=meta.story({args:{queue:loads.pileup}});
export const NoModel=meta.story({args:{queue:loads.noModel},play:async({canvas})=>{await expect(canvas.getByRole("link",{name:"Choose a model"})).toHaveAttribute("href",expect.stringContaining("/admin/models"));}});
