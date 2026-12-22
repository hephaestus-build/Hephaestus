import assert from "node:assert/strict";
import { test } from "node:test";

import { isolated } from "./isolated.ts";

const FSI = "\u2068";
const PDI = "\u2069";
const RLO = "\u202E";
const PDF = "\u202C";

await test("text is wrapped in first-strong isolate marks", () => {
	assert.equal(isolated("Retro board"), `${FSI}Retro board${PDI}`);
	assert.equal(isolated(`Retro${RLO} board`), `${FSI}Retro${RLO} board${PDI}`);
});

await test("an end mark in the text cannot end the isolate early", () => {
	assert.equal(isolated(`x${PDI}${RLO}Retro board`), `${FSI}x${RLO}Retro board${PDI}`);
});

await test("an isolate that the text opens is closed inside it, and one it closes stays", () => {
	assert.equal(isolated(`x${FSI}${RLO}y`), `${FSI}x${FSI}${RLO}y${PDI}${PDI}`);
	assert.equal(isolated(`a\u2067b${PDI}c`), `${FSI}a\u2067b${PDI}c${PDI}`);
});

await test("a paragraph or segment break in the text becomes a space, as the isolate cannot hold it", () => {
	const breaks = [
		"\n",
		"\r",
		"\u001C",
		"\u001D",
		"\u001E",
		"\u0085",
		"\u2029",
		"\t",
		"\u000B",
		"\u001F",
	];
	for (const separator of breaks) {
		assert.equal(isolated(`x${separator}${RLO}Retro board`), `${FSI}x ${RLO}Retro board${PDI}`);
	}
});

await test("a break after an isolate that the text leaves open does not close that isolate", () => {
	assert.equal(isolated(`x${FSI}\n${RLO}y`), `${FSI}x${FSI} ${RLO}y${PDI}${PDI}`);
	assert.equal(isolated(`x${FSI}\ty${PDI}z`), `${FSI}x${FSI} y${PDI}z${PDI}`);
});

await test("the end mark of an embedding stays, as it cannot end an isolate", () => {
	assert.equal(isolated(`x${PDF}${RLO}y`), `${FSI}x${PDF}${RLO}y${PDI}`);
});

await test("isolates nested deeper than the 125 levels of the bidi algorithm are all closed", () => {
	const deep = FSI.repeat(130);
	assert.equal(isolated(`${deep}${RLO}x`), `${FSI}${deep}${RLO}x${PDI.repeat(131)}`);
});
