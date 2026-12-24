import { act } from "@testing-library/react";
import { expect } from "vitest";

import { pageBridge } from "@/lib/page-tools/bridge";

/**
 * Tries every way that a page tool has to press the toggle `value` of the group named `group`, and
 * expects each one refused. Returns what a page tool reads of the group. The caller asserts that its
 * own callback did not run.
 */
export async function expectOnlyThePersonPresses(group: string, value: string, toggle: string) {
	const { agent } = await pageBridge();
	const entry = agent.snapshot().find(({ label }) => label === group);
	if (entry === undefined) {
		throw new Error(`No group named ${group} on the page`);
	}
	for (const step of [
		{ ref: entry.ref, action: "setValue", args: [[value]] },
		{ ref: entry.ref, action: "toggle", args: [value] },
		{ ref: toggle, action: "setPressed", args: [true] },
	]) {
		const { ok } = await act(async () => agent.act({ steps: [step] }));
		expect(ok, `${step.action} on ${step.ref}`).toBe(false);
	}
	return entry;
}
