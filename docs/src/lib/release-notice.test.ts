import assert from "node:assert/strict";
import { test } from "node:test";

import { showsCandidateNotice } from "./release-notice.ts";

await test("only the docs of a 1.0.0 candidate say that 1.0 is in release candidates", () => {
	assert.equal(showsCandidateNotice("v1.0.0-rc.9"), true);
	for (const release of ["v1.0.0", "v1.0.1", "v1.1.0-rc.1", ""]) {
		assert.equal(showsCandidateNotice(release), false, release);
	}
});
