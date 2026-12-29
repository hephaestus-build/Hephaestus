import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, expect, it } from "vitest";
import { Catalog } from "./Catalog";

afterEach(cleanup);

function part(name: string) {
	return { id: name, name, sample: <span>{name} sample</span>, href: `#${name}` };
}
const groups = [
	{
		name: "Places",
		hint: "Find a location",
		parts: [part("Channel"), part("Folder"), part("Room")],
	},
	{ name: "Writing", hint: "Read and reply", parts: [part("Document"), part("Thread")] },
];

it("keeps all headings and links on one page and searches by task", () => {
	render(<Catalog groups={groups} />);
	expect(screen.getAllByRole("link")).toHaveLength(5);
	expect(screen.queryByRole("navigation")).toBeNull();
	fireEvent.input(screen.getByRole("searchbox"), { target: { value: "Read and reply" } });
	expect(screen.getAllByRole("link").map((link) => link.textContent)).toStrictEqual([
		"Document",
		"Thread",
	]);
	fireEvent.input(screen.getByRole("searchbox"), { target: { value: "absent example" } });
	screen.getByRole("status");
});
