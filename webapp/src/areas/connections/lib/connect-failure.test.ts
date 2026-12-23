import { expect, it } from "vitest";

import { ProblemDetailSchema } from "@/api/schemas.gen";

import { CONNECT_FAILURES } from "./connect-failure";

it("has a text for each reason code of the server", () => {
	expect([...CONNECT_FAILURES.keys()].sort()).toStrictEqual(
		[...ProblemDetailSchema.properties.callbackError.examples].sort(),
	);
});
