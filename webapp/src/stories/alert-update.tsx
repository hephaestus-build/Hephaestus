import type { ReactNode } from "react";
import { expect } from "storybook/test";

import { Button } from "@/components/ui/button";

import { Stateful } from "./stateful";

/** Lets a play function simulate a change that comes from outside the component. */
export function ApplyAlertUpdate({ children }: { children: (updated: boolean) => ReactNode }) {
	return (
		<Stateful initial={false}>
			{(updated, setUpdated) => (
				<>
					{children(updated)}
					<Button type="button" onClick={() => setUpdated(true)}>
						Apply update
					</Button>
				</>
			)}
		</Stateful>
	);
}

export async function expectAlertUpdate(
	scope: {
		findByText: (text: string | RegExp) => Promise<HTMLElement>;
		getAllByRole: (role: string) => HTMLElement[];
		queryByText: (text: string | RegExp) => HTMLElement | null;
	},
	message: string | RegExp,
	update: () => Promise<void>,
) {
	const readyRegions = scope.getAllByRole("status").filter((region) => region.textContent === "");
	await expect(scope.queryByText(message)).toBeNull();
	await update();
	const shown = await scope.findByText(message);
	await expect(readyRegions).toContain(shown.closest('[role="status"]'));
}
