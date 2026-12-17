import { fireEvent, type queries, render, screen, within } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";

import type { ModelAssignment, AvailableLlmModel } from "@/api/types.gen";

import { renderWithRouter } from "@/test/router-harness";

import { ModelAssignmentsPage, type ModelAssignmentsPageProps } from "./ModelAssignmentsPage";

const inHouseModel: AvailableLlmModel = {
	dataHandlingTier: "IN_HOUSE",
	id: 20,
	scope: "SHARED",
	displayName: "GPT Test",
	connectionDisplayName: "Shared OpenAI",
	pricingMode: "NO_CHARGE",
	purposes: ["PRACTICE_REVIEW", "CONVERSATION"],
};

const cloudModel: AvailableLlmModel = {
	dataHandlingTier: "CLOUD",
	id: 21,
	scope: "SHARED",
	displayName: "GPT Other",
	connectionDisplayName: "Shared OpenAI",
	pricingMode: "NO_CHARGE",
	purposes: ["PRACTICE_REVIEW", "CONVERSATION"],
};

const inHouseBinding: ModelAssignment = {
	dataHandlingTier: "IN_HOUSE",
	purpose: "PRACTICE_REVIEW",
	instanceModelId: 20,
	enabled: true,
	ready: true,
	timeoutSeconds: 600,
	servedTiers: ["IN_HOUSE", "CLOUD", "UNDECLARED"],
};

function Page(overrides: Partial<ModelAssignmentsPageProps>) {
	return (
		<ModelAssignmentsPage
			workspaceSlug="demo"
			state={{ status: "ready" }}
			bindings={[inHouseBinding]}
			availableModels={[inHouseModel, cloudModel]}
			practicesEnabled
			ownProviderAllowed
			pendingWrites={new Map()}
			onSave={vi.fn()}
			onTurnOff={vi.fn()}
			{...overrides}
		/>
	);
}

function renderAt(overrides: Partial<ModelAssignmentsPageProps>) {
	return render(<Page {...overrides} />);
}

function renderPage(overrides: Partial<ModelAssignmentsPageProps> = {}) {
	const onSave = vi.fn();
	const onTurnOff = vi.fn();
	renderAt({ onSave, onTurnOff, ...overrides });
	return { onSave, onTurnOff };
}

type Scope = ReturnType<typeof within<typeof queries>>;

const UNDECLARED_ROW = "Not declared";

const rowName = (title: string) => new RegExp(`^${title}`, "u");

function purposeRegion(purpose: string): Scope {
	const trigger = screen.getByRole("button", { name: rowName(purpose) });
	if (trigger.getAttribute("aria-expanded") !== "true") {
		fireEvent.click(trigger);
	}
	return within(screen.getByRole("region", { name: purpose }));
}

function row(purpose: string, title: string): Scope {
	return within(purposeRegion(purpose).getByRole("group", { name: title }));
}

const reviewsInHouse = () => row("Practice reviews", "In-house");

const saveButton = (scope: Scope) => scope.getByRole("button", { name: /^Save assignment/u });
const timeoutInput = (scope: Scope) =>
	scope.getByLabelText<HTMLInputElement>(/^Timeout \(seconds\)/u);

describe("ModelAssignmentsPage", () => {
	it("shows the saved Cloud model instead of its In-house fallback while reviews are off", async () => {
		await renderWithRouter(
			<Page
				practicesEnabled={false}
				bindings={[
					inHouseBinding,
					{
						...inHouseBinding,
						dataHandlingTier: "CLOUD",
						instanceModelId: cloudModel.id,
						ready: false,
						servedTiers: [],
					},
				]}
			/>,
			"/w/demo/admin/models",
		);
		const summary = await screen.findByRole("button", { name: rowName("Practice reviews") });
		const cells = within(summary);
		cells.getByText(inHouseModel.displayName);
		cells.getByText(cloudModel.displayName);
		expect(cells.getAllByText("(not used while practice reviews are off)")).toHaveLength(2);
		cells.getByText("none");
		cells.getByText("Off");
		expect(summary.getAttribute("aria-expanded")).toBe("false");
	});

	it("renders one row per tier, with the undeclared one only for reviews", () => {
		renderPage();
		const reviews = purposeRegion("Practice reviews");
		const rowNames = reviews
			.getAllByRole("heading", { level: 4 })
			.map((heading) => heading.textContent);
		expect(rowNames).toStrictEqual(["In-house", "Cloud", UNDECLARED_ROW]);
		expect(
			purposeRegion("Ask Hephaestus").queryByRole("group", { name: UNDECLARED_ROW }),
		).toBeNull();

		const unassignedSwitch = row("Ask Hephaestus", "In-house").getByRole("switch", {
			name: /^Use this model/u,
		});
		expect(unassignedSwitch.getAttribute("aria-checked")).toBe("false");
		expect(unassignedSwitch.getAttribute("aria-disabled")).toBe("true");
	});

	it("shows the binding it saves, so the payload cannot disagree with the controls", () => {
		const { onSave } = renderPage();

		const inHouse = reviewsInHouse();
		inHouse.getByText(/GPT Test/u);
		expect(
			inHouse.getByRole("switch", { name: /^Use this model/u }).getAttribute("aria-checked"),
		).toBe("true");

		fireEvent.click(saveButton(inHouse));

		expect(onSave).toHaveBeenCalledWith(
			{ purpose: "PRACTICE_REVIEW", tier: "IN_HOUSE" },
			expect.objectContaining({ instanceModelId: 20, enabled: true }),
		);
	});

	it("exposes the advanced settings as a disclosure", () => {
		renderPage();

		const inHouse = reviewsInHouse();
		const trigger = inHouse.getByRole("button", { name: /^Advanced/u });
		expect(trigger.getAttribute("aria-expanded")).toBe("false");
		expect(inHouse.queryByLabelText(/^Timeout \(seconds\)/u)).toBeNull();

		fireEvent.click(trigger);

		expect(trigger.getAttribute("aria-expanded")).toBe("true");
		timeoutInput(inHouse);
	});

	it("refuses to save a cleared timeout instead of sending a zero", () => {
		const { onSave } = renderPage();
		const inHouse = reviewsInHouse();

		fireEvent.click(inHouse.getByRole("button", { name: /^Advanced/u }));
		fireEvent.change(timeoutInput(inHouse), { target: { value: "" } });
		fireEvent.click(saveButton(inHouse));

		inHouse.getByText("Enter a number of seconds.");
		expect(timeoutInput(inHouse).getAttribute("aria-invalid")).toBe("true");
		expect(onSave).not.toHaveBeenCalled();
	});

	it("rejects a timeout below the floor and only saves once it is corrected", () => {
		const { onSave } = renderPage();
		const inHouse = reviewsInHouse();

		fireEvent.click(inHouse.getByRole("button", { name: /^Advanced/u }));
		const timeout = timeoutInput(inHouse);
		fireEvent.change(timeout, { target: { value: "5" } });
		fireEvent.click(saveButton(inHouse));

		inHouse.getByText("Enter a whole number of seconds, 30 or more.");
		expect(onSave).not.toHaveBeenCalled();

		fireEvent.change(timeout, { target: { value: "45" } });
		fireEvent.click(saveButton(inHouse));

		expect(onSave).toHaveBeenCalledWith(
			{ purpose: "PRACTICE_REVIEW", tier: "IN_HOUSE" },
			expect.objectContaining({ timeoutSeconds: 45 }),
		);
	});

	it("rejects a timeout above the ceiling, says why, and accepts the ceiling itself", () => {
		const { onSave } = renderPage();
		const inHouse = reviewsInHouse();

		fireEvent.click(inHouse.getByRole("button", { name: /^Advanced/u }));
		const timeout = timeoutInput(inHouse);
		fireEvent.change(timeout, { target: { value: "14400" } });
		fireEvent.click(saveButton(inHouse));

		inHouse.getByText(
			"One attempt of a review stops after three hours, so enter 10800 seconds or less.",
		);
		expect(timeout.getAttribute("aria-invalid")).toBe("true");
		expect(onSave).not.toHaveBeenCalled();

		fireEvent.change(timeout, { target: { value: "10800" } });
		fireEvent.click(saveButton(inHouse));

		expect(onSave).toHaveBeenCalledWith(
			{ purpose: "PRACTICE_REVIEW", tier: "IN_HOUSE" },
			expect.objectContaining({ timeoutSeconds: 10_800 }),
		);
	});

	it("reopens the advanced disclosure when the field that blocked the save is inside it", () => {
		renderPage();
		const inHouse = reviewsInHouse();

		fireEvent.click(inHouse.getByRole("button", { name: /^Advanced/u }));
		fireEvent.change(timeoutInput(inHouse), { target: { value: "" } });
		fireEvent.click(inHouse.getByRole("button", { name: /^Advanced/u }));
		expect(inHouse.queryByLabelText(/^Timeout \(seconds\)/u)).toBeNull();

		fireEvent.click(saveButton(inHouse));

		inHouse.getByText("Enter a number of seconds.");
		expect(document.activeElement).toBe(timeoutInput(inHouse));
	});

	it("offers Clear assignment only for a row that is actually bound", () => {
		const { onTurnOff } = renderPage();

		const clearAssignment = reviewsInHouse().getByRole("button", { name: /^Clear assignment/u });
		expect(screen.getAllByRole("button", { name: /^Clear assignment/u })).toHaveLength(1);

		fireEvent.click(clearAssignment);

		expect(onTurnOff).toHaveBeenCalledWith({ purpose: "PRACTICE_REVIEW", tier: "IN_HOUSE" });
	});
});
