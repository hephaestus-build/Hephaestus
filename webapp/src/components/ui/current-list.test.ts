import { checkServer } from "@ui-sdk/core/testing";
import { expect, it } from "vitest";

import { currentList } from "./current-list";

const rows = `<root><item item-id="one">One</item><item item-id="two">Two</item></root>`;

it("marks only the matching record on the server and none when it is filtered out", () => {
	const html = checkServer(currentList, { currentId: "two" }, rows);
	expect(html.match(/aria-current="true"/gu)).toHaveLength(1);
	expect(html).toMatch(/aria-current="true"[^>]*>Two/u);
	expect(checkServer(currentList, { currentId: "other" }, rows)).not.toContain("aria-current");
});
