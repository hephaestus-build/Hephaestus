import { render, screen } from "@testing-library/react";
import { expect, it } from "vitest";

import { QueryErrorAlert } from "./QueryErrorAlert";

// A test, not a story: the lint rule for UI text does not accept this contraction in a story.
it.each([
	[403, "You do not have access to the sync history"],
	[404, "We could not find the sync history"],
	[500, "Couldn’t load the sync history"],
])("titles a failed load with status %i", (status, title) => {
	render(<QueryErrorAlert error={{ status }} title="Couldn’t load the sync history" />);
	expect(screen.getByRole("alert").textContent).toContain(title);
});
