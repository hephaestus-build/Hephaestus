import { writeFileSync } from "node:fs";
import { URL } from "node:url";
import { readSchemas, readResults } from "./src/reviews/workflows/contract/work.ts";

writeFileSync(
	new URL("../server/application/src/main/resources/contracts/work-reads.json", import.meta.url),
	`${JSON.stringify(
		{
			inputs: readSchemas,
			page: readResults.find,
			open: readResults.open,
			history: readResults.history,
		},
		null,
		"\t",
	)}\n`,
);
