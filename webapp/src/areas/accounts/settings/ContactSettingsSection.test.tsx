import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";

import type { ContactSettings } from "./contact-settings";
import { ContactSettingsSection, type ContactSettingsSectionState } from "./ContactSettingsSection";

const DEFAULTS: ContactSettings = {
	initiative: { value: "SOMETIMES", isDefault: true },
	preferredRoute: { value: "APP", isDefault: true },
	paused: { value: false, isDefault: true },
	revision: 3,
};

const CHOSEN: ContactSettings = {
	initiative: { value: "OFTEN", isDefault: false },
	preferredRoute: { value: "SLACK_DM", isDefault: false },
	paused: { value: false, isDefault: true },
	revision: 4,
};

type Ready = Extract<ContactSettingsSectionState, { status: "ready" }>;

function ready(fields: Partial<Omit<Ready, "status" | "onChange" | "onReset">> = {}) {
	return {
		status: "ready",
		settings: DEFAULTS,
		pending: false,
		onChange: vi.fn(),
		onReset: vi.fn(),
		...fields,
	} satisfies ContactSettingsSectionState;
}

const INITIATIVE = "Notifications about what Hephaestus noticed";
const ROUTE = "Where Hephaestus reaches you";

describe("ContactSettingsSection", () => {
	it("marks each setting that follows the default, and offers no reset for it", () => {
		render(<ContactSettingsSection state={ready()} />);

		expect(screen.getAllByText("Default")).toHaveLength(3);
		expect(screen.queryAllByRole("button", { name: /^Use default/u })).toStrictEqual([]);
		screen.getByText(/At most one a day\./u);
	});

	it("resets only a setting the person chose", async () => {
		const state = ready({ settings: CHOSEN });
		render(<ContactSettingsSection state={state} />);

		expect(screen.getAllByText("Default")).toHaveLength(1);
		expect(screen.queryByRole("button", { name: "Use default for Pause Hephaestus" })).toBeNull();
		await userEvent.click(screen.getByRole("button", { name: `Use default for ${INITIATIVE}` }));
		await userEvent.click(screen.getByRole("button", { name: `Use default for ${ROUTE}` }));

		expect(state.onReset.mock.calls).toStrictEqual([["initiative"], ["preferredRoute"]]);
	});

	it("pauses Hephaestus", async () => {
		const state = ready();
		render(<ContactSettingsSection state={state} />);

		await userEvent.click(screen.getByRole("switch", { name: "Pause Hephaestus" }));

		expect(state.onChange.mock.calls).toStrictEqual([["paused", true]]);
	});

	it("holds every control while a change saves", () => {
		render(<ContactSettingsSection state={ready({ settings: CHOSEN, pending: true })} />);

		expect(screen.getByRole("switch", { name: "Pause Hephaestus" }).getAttribute("aria-busy")).toBe(
			"true",
		);
		expect(screen.getByRole("button", { name: `Use default for ${INITIATIVE}` })).toHaveProperty(
			"disabled",
			true,
		);
	});

	it("shows the current settings when they changed somewhere else", () => {
		const { rerender } = render(<ContactSettingsSection state={ready()} />);
		const regions = screen.getAllByRole("status").filter((region) => region.textContent === "");
		const title = "Your contact settings changed somewhere else";
		expect(screen.queryByText(title)).toBeNull();

		rerender(<ContactSettingsSection state={ready({ saveProblem: { kind: "stale" } })} />);

		const region = screen.getByText(title).closest('[role="status"]');
		expect(regions).toContain(region);
		expect(region?.textContent).toContain(
			"These are the current settings. Make your change again.",
		);
	});

	it("says a failed change was not saved", () => {
		render(
			<ContactSettingsSection
				state={ready({ saveProblem: { kind: "failed", error: new Error("Network down") } })}
			/>,
		);

		screen.getByText("Your change was not saved");
	});

	it("names a value this release does not know without showing its code", () => {
		render(
			<ContactSettingsSection
				state={ready({
					settings: { ...DEFAULTS, initiative: { value: "WEEKLY", isDefault: false } },
				})}
			/>,
		);

		screen.getByText("Another choice");
		// The select's form input carries the value for a form submit, hidden from every reader.
		expect(
			screen.queryByText("WEEKLY", { ignore: "script, style, [aria-hidden='true']" }),
		).toBeNull();
	});

	it("shows no setting while the settings load", () => {
		render(<ContactSettingsSection state={{ status: "loading" }} />);

		expect(screen.queryByRole("switch")).toBeNull();
	});

	it("offers Retry when the settings cannot load", async () => {
		const onRetry = vi.fn();
		render(
			<ContactSettingsSection
				state={{ pending: false, status: "error", error: new Error("Network down"), onRetry }}
			/>,
		);

		await userEvent.click(screen.getByRole("button", { name: "Retry" }));
		expect(onRetry).toHaveBeenCalledOnce();
	});
});
