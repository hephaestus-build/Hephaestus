import { expect, it } from "vitest";

import { outcomeLabel } from "./outcome-defs";

it("counts the problems of a not met check, and says the outcome alone where none is counted", () => {
	expect(outcomeLabel("NOT_MET", 3)).toBe("Not met · 3 problems");
	expect(outcomeLabel("NOT_MET", 1)).toBe("Not met · 1 problem");
	expect(outcomeLabel("NOT_MET", undefined)).toBe("Not met");
	expect(outcomeLabel("COULD_NOT_DETERMINE", 0)).toBe("Could not determine");
});
