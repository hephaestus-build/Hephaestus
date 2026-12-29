import { describe, expect, it } from "vitest";

import { avatarOfSize, getInitials } from "./avatar";

describe("getInitials", () => {
	it("takes the first letters of the first and last words of a name", () => {
		expect(getInitials("Ada Lovelace")).toBe("AL");
		expect(getInitials("Jane van der Doe")).toBe("JD");
	});

	it("skips words that start with a digit", () => {
		expect(getInitials("Synthetic developer 05")).toBe("SD");
		expect(getInitials(undefined, "synthetic-developer-01")).toBe("SD");
	});

	it("splits a login on hyphens, underscores and dots", () => {
		expect(getInitials(undefined, "jane_doe")).toBe("JD");
		expect(getInitials(undefined, "jane.doe")).toBe("JD");
	});

	it("takes two letters of a single word", () => {
		expect(getInitials("Alice")).toBe("AL");
		expect(getInitials(undefined, "octocat")).toBe("OC");
		expect(getInitials(undefined, "r2d2")).toBe("RD");
	});

	it("falls back to the login when the name has no letters", () => {
		expect(getInitials("42", "alice")).toBe("AL");
	});

	it("keeps something when nothing starts with a letter", () => {
		expect(getInitials(undefined, "123")).toBe("12");
		expect(getInitials()).toBe("?");
	});
});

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
