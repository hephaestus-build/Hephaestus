import { expect, it } from "vitest";

import { WorkspaceStatusSchema } from "@/api/schemas.gen";
import { WORKSPACE_STATUS_DEFS } from "@/modules/organizations/workspaces/workspace-status-defs";

it("names every workspace status in the API", () => {
	expect(Object.keys(WORKSPACE_STATUS_DEFS).sort()).toStrictEqual(
		[...WorkspaceStatusSchema.examples].sort(),
	);
});
