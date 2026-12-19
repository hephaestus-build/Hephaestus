import { render } from "@testing-library/react";
import { expect, it } from "vitest";

import { ContributorSection } from "./ContributorSection";

it("credits contributors when no contributor records are available", () => {
	const { container } = render(
		<ContributorSection contributors={[]} loading={false} isError={false} />,
	);
	expect(container.textContent).toBe(
		"Contributors — students, researchers and open-source contributors have built Hephaestus.",
	);
});
