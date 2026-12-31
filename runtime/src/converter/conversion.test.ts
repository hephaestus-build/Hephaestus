import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import test from "node:test";

import { catalog, packageDigest, verifySource } from "./conversion.ts";
import { release, verifyExecutable } from "./release.ts";

await test("verify the reviewed source and executable separately for every package", () => {
	assert.deepEqual(
		release.map((item) => item.workflow),
		[...catalog.keys()],
	);
	assert.equal(release.length, 15);
	for (const { workflow, files, runtimePackage } of release) {
		const digests = catalog.get(workflow);
		assert.ok(digests);
		assert.equal(packageDigest(files), digests.source);
		assert.equal(
			createHash("sha256").update(runtimePackage.source).digest("hex"),
			digests.executable,
		);
		assert.throws(
			() => verifySource(workflow, { "workflow.ts": `${files["workflow.ts"]}\n` }),
			/source/u,
		);
		assert.throws(() => verifyExecutable(workflow, `${runtimePackage.source}\n`), /executable/u);
	}
});
