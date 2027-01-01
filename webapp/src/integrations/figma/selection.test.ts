import { expect, it } from "vitest";
import { authorizeAccess, takeDestination } from "./access";
import { designAddress, fileKey, linkedFrame, scopeText, selectionScope } from "./selection";

it.each(["file", "design", "board"])(
	"takes the file key from a %s link, including links to a node",
	(kind) => {
		const url = `https://www.figma.com/${kind}/abc123/Payment?node-id=6-7&version-id=41`;
		expect(fileKey(url)).toBe("abc123");
		expect(selectionScope(url)).toBe("file:abc123");
	},
);

it.each([
	"",
	"https://figma.com.example/design/abc123",
	"https://www.figma.com:8080/design/abc123",
	"http://www.figma.com/design/abc123",
	"https://fake@www.figma.com/design/abc123",
	"https://www.figma.com/files/project/1",
	"https://www.figma.com/board/one%2Ftwo",
	"9".repeat(31),
])("refuses an ambiguous selection %s", (input) => {
	expect(selectionScope(input)).toBeUndefined();
});

it.each(["file:abc123", "folder:234"])(
	"writes %s as text that reads as the same scope",
	(scope) => {
		expect(selectionScope(scopeText(scope))).toBe(scope);
	},
);

it("accepts a project only for the workspace connection", () => {
	expect(selectionScope(" 234 ")).toBe("folder:234");
	expect(fileKey("234")).toBeUndefined();
});

const state = "5d670a90-f8ab-4839-9b5b-62132721c218";
const path = { workspaceSlug: "acme", connectionId: 17 };
it("consumes only the member's original workspace and connection once", () => {
	sessionStorage.setItem(`figma-access:${state}`, JSON.stringify(path));
	expect(takeDestination(null)).toBeUndefined();
	expect(takeDestination("invalid")).toBeUndefined();
	expect(takeDestination(state)).toStrictEqual(path);
	expect(takeDestination(state)).toBeUndefined();
});
it("refuses a corrupted return path and a foreign sign-in page", () => {
	sessionStorage.setItem(
		`figma-access:${state}`,
		JSON.stringify({ ...path, workspaceSlug: "/unsafe" }),
	);
	expect(takeDestination(state)).toBeUndefined();
	expect(() => authorizeAccess(`https://www.figma.com.example/oauth?state=${state}`, path)).toThrow(
		"Invalid Figma authorization address.",
	);
	expect(takeDestination(state)).toBeUndefined();
});

it("resolves only the intended frame without sending the share token or the file title", () => {
	const url = "https://www.figma.com/design/abc123/Payment?node-id=6-7&version-id=41";
	expect(designAddress(`${url}&t=ignored#comment`)).toBe(
		"https://www.figma.com/design/abc123?node-id=6-7&version-id=41",
	);
	expect(designAddress(`${url}&node-id=1-2`)).toBeUndefined();
	expect(designAddress(`${url}&version-id=42`)).toBeUndefined();
	expect(designAddress(url.replace("www.figma.com", "www.figma.com.example"))).toBeUndefined();
	expect(linkedFrame("frame:6:7@41")).toStrictEqual({ node: "6:7", version: "41" });
	expect(linkedFrame("frame:6:7")).toStrictEqual({ node: "6:7", version: undefined });
	expect(linkedFrame("frame:6:7@41/42")).toBeUndefined();
});
