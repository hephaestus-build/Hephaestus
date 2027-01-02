import { expect, it } from "vitest";
import { authorizeAccess, takeDestination } from "./figma-access";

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
