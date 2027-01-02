import { cleanup, fireEvent, render, screen, within } from "@testing-library/react";
import { afterEach, expect, it } from "vitest";

import { PrimitiveCatalog } from "./PrimitiveCatalog";
import { previews } from "./PrimitivePreviews";
import { primitiveFile, primitiveDocs } from "./story-groups";

afterEach(cleanup);

it("renders a live example and a docs link for each library entry", () => {
	const { container } = render(<PrimitiveCatalog />);
	const headings = container.querySelectorAll<HTMLElement>("section h3");
	expect(headings).toHaveLength(Object.keys(previews).length);
	for (const heading of headings) {
		const link = within(heading).getByRole("link");
		expect(link.getAttribute("href")).toBe(primitiveDocs(primitiveFile(link.textContent)));
		expect(heading.nextElementSibling?.childElementCount).toBeGreaterThan(0);
	}
});

it("finds controls by task and recovers from an empty search", () => {
	render(<PrimitiveCatalog />);
	const search = screen.getByRole("searchbox", { name: "Find a primitive" });
	fireEvent.input(search, { target: { value: "  DECISION " } });
	expect(screen.getByRole("link", { name: "Dialog" }).getAttribute("href")).toBe(
		"./?path=/docs/ui-overlays-dialog--docs",
	);
	expect(screen.queryByRole("link", { name: "Input" })).toBeNull();
	fireEvent.input(search, { target: { value: "missing control" } });
	expect(screen.getByText(/No matching examples/u).textContent).toContain("No matching examples");
	fireEvent.input(search, { target: { value: "" } });
	expect(screen.getByRole("link", { name: "Pagination" }).getAttribute("href")).toBe(
		"./?path=/docs/ui-navigation-pagination--docs",
	);
});

it("ranks matching components and keeps the initial examples closed until requested", async () => {
	render(<PrimitiveCatalog />);
	expect(screen.queryByRole("dialog")).toBeNull();
	screen.getByRole("button", { name: "Read guidance" });
	fireEvent.click(screen.getByRole("button", { name: "Save draft" }));
	screen.getByRole("button", { name: "Undo save" });
	const search = screen.getByRole("searchbox", { name: "Find a primitive" });
	fireEvent.input(search, { target: { value: "sgmctl" } });
	await screen.findByRole("link", { name: "Segmented Control" });
	fireEvent.input(search, { target: { value: "input" } });
	await screen.findByRole("link", { name: "Password Input" });
	expect(document.querySelector("section h3 a")?.textContent).toBe("Input");
});
