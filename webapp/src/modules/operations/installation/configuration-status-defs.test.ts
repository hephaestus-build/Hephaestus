import { it, expect } from "vitest";
import { ConfigurationRequirementSchema, ConfigurationStatusSchema } from "@/api/schemas.gen";
import {
	CONFIGURATION_REQUIREMENT_DEFS,
	CONFIGURATION_STATUS_DEFS,
} from "@/modules/operations/installation/configuration-status-defs";

it("the configuration requirement words name every value that the API lists", () => {
	expect(Object.keys(CONFIGURATION_REQUIREMENT_DEFS).sort()).toStrictEqual(
		[...ConfigurationRequirementSchema.examples].sort(),
	);
});

it("the configuration status words name every value that the API lists", () => {
	expect(Object.keys(CONFIGURATION_STATUS_DEFS).sort()).toStrictEqual(
		[...ConfigurationStatusSchema.examples].sort(),
	);
});
