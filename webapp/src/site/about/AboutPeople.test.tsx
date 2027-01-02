import { render } from "@testing-library/react";
import { expect, it } from "vitest";

import { Contributors } from "./AboutPeople";

it("asks the host of a contributor's picture for the size that the grid shows", () => {
	const { container } = render(
		<Contributors
			contributors={[
				{
					id: 1,
					login: "ada-lindqvist",
					name: "Ada Lindqvist",
					avatarUrl: "https://avatars.githubusercontent.com/u/1?v=4",
					htmlUrl: "https://example.com/ada-lindqvist",
				},
			]}
			contributorsState={{ status: "ready" }}
		/>,
	);
	expect(container.querySelector("img")?.getAttribute("src")).toBe(
		"https://avatars.githubusercontent.com/u/1?v=4&s=96",
	);
});
