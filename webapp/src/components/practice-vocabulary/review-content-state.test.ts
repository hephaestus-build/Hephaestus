import { describe, expect, it } from "vite-plus/test";

import { WITHHELD_CONTENT, withheldContentWords } from "./review-content-state";

describe("withheldContentWords", () => {
	it("says nothing for a review whose content shows", () => {
		expect(withheldContentWords("SHOWN")).toBeUndefined();
	});

	it("names each state that withholds the content", () => {
		expect(withheldContentWords("HIDDEN")).toBe(WITHHELD_CONTENT.HIDDEN);
		expect(withheldContentWords("UNAVAILABLE")).toBe(WITHHELD_CONTENT.UNAVAILABLE);
	});

	// A public operation's enum is open (ADR 0103 rule 3): a newer server may send a state this client does not know.
	it("reads a state it does not know as the line that claims no cause", () => {
		expect(withheldContentWords("RESTRICTED")).toBe(WITHHELD_CONTENT.HIDDEN);
	});
});
