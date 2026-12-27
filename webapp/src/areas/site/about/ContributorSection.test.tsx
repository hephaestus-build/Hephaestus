import { render } from "@testing-library/react";
import { expect, it } from "vitest";

import { ContributorSection } from "./ContributorSection";

it("credits contributors when no contributor records are available", () => {
	const { container } = render(<ContributorSection people={[]} state={{ status: "ready" }} />);
	expect(container.textContent).toBe(
		"Contributors — students, researchers and open-source contributors have built Hephaestus.",
	);
});
