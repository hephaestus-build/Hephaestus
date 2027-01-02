import { act, fireEvent, render, screen } from "@testing-library/react";
import { useState } from "react";
import { expect, it, vi } from "vitest";
import type { LearningRelease } from "@/api/types.gen";

import { LearningReleasesPage } from "./LearningReleasesPage";
import { releases } from "./manage-examples";

const [first] = releases;
if (first === undefined) {
	throw new Error("The Learning fixtures have no release");
}
const compared: LearningRelease = first;

/** The route of the test: `read` gives the page the list of a later read. */
const route = { read: (_releases: readonly LearningRelease[]): void => undefined };

function Route({ onTake, onKeep }: { onTake: () => void; onKeep: () => void }) {
	const [list, setList] = useState<readonly LearningRelease[]>([compared]);
	route.read = setList;
	return (
		<LearningReleasesPage
			back={<a href="/learning">Back to Learning</a>}
			state={{ status: "ready", releases: list }}
			pending={null}
			changedKey={null}
			entryLink={() => <a href="/entry" />}
			onTake={onTake}
			onKeep={onKeep}
		/>
	);
}

const decision = (name: string) => screen.queryByRole("button", { name });

it.each([
	["the catalog released it again", { offeredTag: "v2.5.0" }],
	["the workspace published a version", { currentVersion: 4 }],
])("offers no decision on a text that the admin did not compare: %s", async (_case, change) => {
	const onTake = vi.fn();
	const onKeep = vi.fn();
	render(<Route onTake={onTake} onKeep={onKeep} />);
	const later = { ...compared, ...change };

	await act(async () => route.read([later]));

	screen.getByText("This text changed after you opened the page");
	expect(decision("Take the new text")).toBeNull();
	expect(decision("Keep ours")).toBeNull();

	fireEvent.click(screen.getByRole("button", { name: "Decide on this text" }));
	fireEvent.click(screen.getByRole("button", { name: "Keep ours" }));

	expect(onKeep).toHaveBeenCalledWith(later);
	expect(onTake).not.toHaveBeenCalled();
});
