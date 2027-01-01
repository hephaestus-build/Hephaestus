import { describe, expect, it } from "vitest";

import { avatarOfSize } from "./picture-size";

describe("avatarOfSize", () => {
	it("asks GitHub for the size and keeps the version of the picture", () => {
		expect(avatarOfSize("https://avatars.githubusercontent.com/u/1?v=4", 96)).toBe(
			"https://avatars.githubusercontent.com/u/1?v=4&s=96",
		);
	});

	it("leaves the address of another host alone, and no address at all", () => {
		expect(avatarOfSize("https://gitlab.example.org/a.png", 96)).toBe(
			"https://gitlab.example.org/a.png",
		);
		expect(avatarOfSize("", 96)).toBe("");
	});
});
