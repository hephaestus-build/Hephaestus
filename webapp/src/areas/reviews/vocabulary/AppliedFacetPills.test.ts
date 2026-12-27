import { expect, it } from "vitest";
import { facetPills } from "./AppliedFacetPills";

it("keeps a filter pill whose value the options cannot name, without printing the value", () => {
	const [pill] = facetPills("Group", [], ["code-quality"], () => undefined);
	expect(pill?.label).toBe("Selected");
});
