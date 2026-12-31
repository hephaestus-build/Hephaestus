import { expect, it } from "vitest";

import { definitionFor } from "@/components/patterns/status/status-def";

import { MODEL_PURPOSE_DEFS, UNKNOWN_MODEL_PURPOSE_DEF } from "./model-purpose-defs";

it("names a purpose that this build does not know as an unknown model purpose", () => {
	const purpose = definitionFor(MODEL_PURPOSE_DEFS, "NEW_PURPOSE", UNKNOWN_MODEL_PURPOSE_DEF);
	expect(purpose.title).toBe("Unknown model purpose");
});
