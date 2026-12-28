import { Link } from "@tanstack/react-router";
import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, type Mock, vi } from "vitest";

import { pageBridge } from "@/lib/page-tools/bridge";
import { deferred } from "@/test/async";
import { renderWithRouter } from "@/test/router-harness";

import { mockDefinitionOptions, mockScan, practiceValueOf } from "./fixtures";
import {
	PracticeDefinitionForm,
	type PracticeDefinitionSubmission,
} from "./PracticeDefinitionForm";

vi.mock("@/areas/practices/admin/practice-editor/CodeEditor", () => ({
	CodeEditor: () => <div />,
}));

type Submit = (value: PracticeDefinitionSubmission) => void | Promise<void>;

async function renderCreateForm(onSubmit: Submit) {
	return renderWithRouter(
		<PracticeDefinitionForm
			mode="create"
			groups={[]}
			definitionOptions={mockDefinitionOptions}
			pending={false}
			cancelAction={<Link to="/">Cancel</Link>}
			onSubmit={onSubmit}
		/>,
		"/admin/practices/new",
	);
}

async function renderEditForm(onSubmit: Submit, initialData = practiceValueOf()) {
	return renderWithRouter(
		<PracticeDefinitionForm
			mode="edit"
			groups={[{ slug: "review-ready-work", name: "Review-ready work" }]}
			definitionOptions={mockDefinitionOptions}
			initialData={initialData}
			pending={false}
			cancelAction={<Link to="/">Cancel</Link>}
			onSubmit={onSubmit}
		/>,
		"/admin/practices/new",
	);
}

function submitted(onSubmit: Mock<Submit>): PracticeDefinitionSubmission {
	const [value] = onSubmit.mock.lastCall ?? [];
	if (value === undefined) {
		throw new Error("The form submitted nothing");
	}
	return value;
}

const nameField = () => screen.getByRole<HTMLInputElement>("textbox", { name: /^Name/u });
const slugField = () => screen.getByRole<HTMLInputElement>("textbox", { name: "Identifier" });
const appliesWhenField = () =>
	screen.getByRole<HTMLTextAreaElement>("textbox", { name: "File paths 1" });

async function openTechnicalSettings() {
	fireEvent.click(screen.getByRole("button", { name: /Technical settings/u }));
	return screen.findByRole("textbox", { name: "Identifier" });
}

async function fillValidDraft() {
	fireEvent.change(nameField(), { target: { value: "Explain what changed and why" } });
	fireEvent.change(screen.getByRole("textbox", { name: /What to look for/u }), {
		target: { value: "Look for a description that explains the behaviour change." },
	});
	fireEvent.click(screen.getByRole("button", { name: "Choose sources" }));
	const core = await screen.findByRole("radiogroup", { name: "How Pull request details is read" });
	fireEvent.click(within(core).getByRole("radio", { name: "Required" }));
}

describe("the definition an edit submits", () => {
	it("gives back an untouched practice as the one closed definition it loaded", async () => {
		const onSubmit = vi.fn<Submit>();
		await renderEditForm(onSubmit, practiceValueOf({ scan: mockScan }));
		fireEvent.click(screen.getByRole("button", { name: "Save changes" }));
		await waitFor(() => expect(onSubmit).toHaveBeenCalledOnce());
		expect(submitted(onSubmit)).toStrictEqual(practiceValueOf({ scan: mockScan }));
	});

	it("preserves saved scan settings after a name change without showing scan controls", async () => {
		const scan = { ...mockScan, reads: { ...mockScan.reads, contract: "1.0.0" } };
		const onSubmit = vi.fn<Submit>();
		await renderEditForm(onSubmit, practiceValueOf({ scan }));
		expect(screen.queryByRole("switch", { name: "Include in scans" })).toBeNull();
		fireEvent.change(nameField(), { target: { value: "Explain every change" } });
		fireEvent.click(screen.getByRole("button", { name: "Save changes" }));
		await waitFor(() => expect(onSubmit).toHaveBeenCalledOnce());
		expect(submitted(onSubmit).definition.scan).toStrictEqual(scan);
	});

	it("shows the kind of an existing practice without offering to change it", async () => {
		await renderEditForm(vi.fn());
		expect(screen.queryByRole("radio", { name: /^Issue/u })).toBeNull();
		const note = screen.getByText("You cannot change this after the practice exists.");
		expect(note.previousElementSibling?.textContent).toBe("Pull request");
	});

	it("saves Going well, which every practice can say", async () => {
		const onSubmit = vi.fn<Submit>();
		await renderEditForm(onSubmit);
		fireEvent.change(screen.getByRole("textbox", { name: "Going well" }), {
			target: { value: "You keep every change to one purpose." },
		});
		fireEvent.click(screen.getByRole("button", { name: "Save changes" }));
		await waitFor(() => expect(onSubmit).toHaveBeenCalledOnce());
		expect(submitted(onSubmit).definition.guidance.goingWell).toBe(
			"You keep every change to one purpose.",
		);
	});

	it("keeps the identifier when the practice is renamed", async () => {
		const onSubmit = vi.fn<Submit>();
		await renderEditForm(onSubmit);
		await openTechnicalSettings();
		fireEvent.change(nameField(), { target: { value: "Small, reviewable changes" } });
		expect(slugField().value).toBe("keep-the-change-reviewable");
		fireEvent.click(screen.getByRole("button", { name: "Save changes" }));
		await waitFor(() => expect(onSubmit).toHaveBeenCalledOnce());
		expect(submitted(onSubmit)).toMatchObject({
			slug: "keep-the-change-reviewable",
			definition: { name: "Small, reviewable changes" },
		});
	});
});

describe("Reviewed by", () => {
	it("keeps the read sources, script and scan with Nobody, so choosing Hephaestus again restores them", async () => {
		const onSubmit = vi.fn<Submit>();
		const value = practiceValueOf({ script: "export default 1;", scan: mockScan });
		await renderEditForm(onSubmit, value);
		fireEvent.click(screen.getByRole("radio", { name: /^Nobody/u }));
		screen.getByText(
			"Hephaestus keeps the read sources, the practice script and the repository review settings unused while it does not review this practice. Choose Hephaestus again to use them.",
		);
		fireEvent.click(screen.getByRole("button", { name: "Save changes" }));
		await waitFor(() => expect(onSubmit).toHaveBeenCalledOnce());
		const saved = submitted(onSubmit).definition;
		expect(saved).toMatchObject({
			reviewedBy: { by: "NOBODY", humanReason: null },
			reads: value.definition.reads,
			script: "export default 1;",
			scan: mockScan,
		});
	});

	it("refuses People without a reason, and saves the reason it is given", async () => {
		const onSubmit = vi.fn<Submit>();
		await renderEditForm(onSubmit);
		fireEvent.click(screen.getByRole("radio", { name: /^People/u }));
		fireEvent.click(screen.getByRole("button", { name: "Save changes" }));
		expect(onSubmit).not.toHaveBeenCalled();
		expect(
			screen.getAllByText("Say why people review this practice, in at most 500 characters.").length,
		).toBeGreaterThan(0);

		fireEvent.change(screen.getByRole("textbox", { name: /Why do people review it/u }), {
			target: { value: "The decision was made in a meeting." },
		});
		fireEvent.click(screen.getByRole("button", { name: "Save changes" }));
		await waitFor(() => expect(onSubmit).toHaveBeenCalledOnce());
		expect(submitted(onSubmit).definition.reviewedBy).toStrictEqual({
			by: "PEOPLE",
			humanReason: {
				description: "The decision was made in a meeting.",
			},
			limits: [],
		});
	});
});

describe("About", () => {
	it("offers the work itself and saves it as no role", async () => {
		const onSubmit = vi.fn<Submit>();
		await renderEditForm(onSubmit, practiceValueOf({ about: null }));
		expect(screen.getByRole("combobox", { name: /^About/u }).textContent).toContain("The work");
		fireEvent.click(screen.getByRole("button", { name: "Save changes" }));
		await waitFor(() => expect(onSubmit).toHaveBeenCalledOnce());
		expect(submitted(onSubmit).definition.about).toBeNull();
	});
});

describe("Applies when", () => {
	it("does not save an empty condition while keeping it visible", async () => {
		const onSubmit = vi.fn<Submit>();
		await renderEditForm(onSubmit);
		fireEvent.click(screen.getByRole("button", { name: "Add condition" }));
		fireEvent.click(screen.getByRole("button", { name: "Save changes" }));
		expect(onSubmit).not.toHaveBeenCalled();
		expect(appliesWhenField().value).toBe("");
		expect(screen.getAllByText("Enter a value for each condition.").length).toBeGreaterThan(0);
	});

	it("asks for Otherwise once there are conditions, and saves both", async () => {
		const onSubmit = vi.fn<Submit>();
		await renderEditForm(onSubmit);
		fireEvent.click(screen.getByRole("button", { name: "Add condition" }));
		fireEvent.change(appliesWhenField(), { target: { value: "**/*.swift" } });
		fireEvent.change(screen.getByRole("textbox", { name: /^Otherwise/u }), {
			target: { value: "the change touches no Swift source file" },
		});
		fireEvent.click(screen.getByRole("button", { name: "Save changes" }));
		await waitFor(() => expect(onSubmit).toHaveBeenCalledOnce());
		expect(submitted(onSubmit).definition.appliesWhen).toStrictEqual({
			anyOf: [{ changedPath: ["**/*.swift"] }],
			otherwise: "the change touches no Swift source file",
		});
	});
});

describe("the kind a practice is created for", () => {
	it("offers no applicability conditions for the issue options returned by the server", async () => {
		await renderCreateForm(vi.fn());
		fireEvent.click(screen.getByRole("radio", { name: /^Issue/u }));
		expect(screen.getByRole<HTMLButtonElement>("button", { name: "Add condition" }).disabled).toBe(
			true,
		);
		expect(screen.queryByRole("combobox", { name: "Condition 1" })).toBeNull();
		expect(screen.queryByRole("textbox", { name: "File paths 1" })).toBeNull();
	});

	it("restores each kind's conditions when the item kind changes", async () => {
		await renderCreateForm(vi.fn());
		fireEvent.click(screen.getByRole("radio", { name: /^Pull request review/u }));
		fireEvent.click(screen.getByRole("button", { name: "Add condition" }));
		const user = userEvent.setup();
		await user.click(screen.getByRole("combobox", { name: "Source 1" }));
		await user.click(await screen.findByRole("option", { name: "Review decision bodies" }));
		fireEvent.click(screen.getByRole("radio", { name: /^Pull request\b(?! review)/u }));
		expect(screen.queryByRole("combobox", { name: "Source 1" })).toBeNull();
		fireEvent.click(screen.getByRole("radio", { name: /^Pull request review/u }));
		expect(screen.getByRole("combobox", { name: "Source 1" }).textContent).toContain(
			"Review decision bodies",
		);
	});
});

describe("the identifier a practice is created under", () => {
	it("follows the name until an author writes one of their own", async () => {
		await renderCreateForm(vi.fn());
		await openTechnicalSettings();

		fireEvent.change(nameField(), { target: { value: "Small changes" } });
		expect(slugField().value).toBe("small-changes");

		// The identifier cannot be changed after the practice exists, so an author who takes it over
		// has made a decision the name is not allowed to overwrite behind them.
		fireEvent.change(slugField(), { target: { value: "reviewable-diffs" } });
		fireEvent.change(nameField(), { target: { value: "Small, reviewable changes" } });

		expect(slugField().value).toBe("reviewable-diffs");
		expect(nameField().value).toBe("Small, reviewable changes");
	});

	it("can be handed back to the name", async () => {
		await renderCreateForm(vi.fn());
		await openTechnicalSettings();

		fireEvent.change(nameField(), { target: { value: "Small changes" } });
		fireEvent.change(slugField(), { target: { value: "reviewable-diffs" } });
		fireEvent.click(screen.getByRole("button", { name: "Reset to generated identifier" }));

		expect(slugField().value).toBe("small-changes");

		fireEvent.change(nameField(), { target: { value: "Small, reviewable changes" } });
		expect(slugField().value).toBe("small-reviewable-changes");
	});
});

/**
 * `pending` drops the instant the mutation resolves and the caller navigates on the next line, so
 * a guard released on it races that navigation and asks to discard a save that just succeeded.
 */
describe("the unsaved-changes guard around a save", () => {
	it("keeps the draft on a field link and guards a change of drawer on the same page", async () => {
		const { router } = await renderCreateForm(vi.fn());
		fireEvent.change(nameField(), { target: { value: "A draft" } });
		const { pathname } = router.state.location;
		await act(async () => router.history.push(`${pathname}#practice-name`));
		await waitFor(() => expect(router.state.location.hash).toBe("practice-name"));
		expect(screen.queryByRole("alertdialog")).toBeNull();
		expect(nameField().value).toBe("A draft");

		await act(async () => router.history.push(`${pathname}?panel=another`));
		await screen.findByRole("alertdialog", { name: "Discard unsaved changes?" });
	});

	it("stays out of the way of a caller navigating after a successful save", async () => {
		const saved = deferred<undefined>();
		const { router } = await renderCreateForm(async () => saved.promise);
		await fillValidDraft();

		fireEvent.click(screen.getByRole("button", { name: "Create practice" }));
		saved.resolve(undefined);
		await saved.promise;
		fireEvent.click(screen.getByRole("link", { name: "Cancel" }));

		// The navigation went through rather than merely not having been interrupted yet.
		await waitFor(() => expect(router.state.location.pathname).toBe("/"));
		expect(screen.queryByRole("alertdialog")).toBeNull();
	});

	it("comes back down when the save is refused", async () => {
		const failed = deferred<undefined>();
		await renderCreateForm(async () => failed.promise);
		await fillValidDraft();

		fireEvent.click(screen.getByRole("button", { name: "Create practice" }));
		// The guard re-arms from `track`'s rejection handler, so the click below has to wait for
		// React to have processed it.
		await act(async () => {
			failed.reject(new Error("Conflict"));
			await Promise.allSettled([failed.promise]);
		});
		fireEvent.click(screen.getByRole("link", { name: "Cancel" }));

		// The draft is still the only copy of this practice, so leaving has to be a decision again.
		await screen.findByRole("alertdialog", { name: "Discard unsaved changes?" });
	});

	it("is left exactly as it was by a caller that says nothing", async () => {
		// A caller returning `void` is not reporting success — holding the guard down on that would
		// leave a failed save unprotected for good.
		await renderCreateForm(vi.fn());
		await fillValidDraft();

		fireEvent.click(screen.getByRole("button", { name: "Create practice" }));
		fireEvent.click(screen.getByRole("link", { name: "Cancel" }));

		await screen.findByRole("alertdialog", { name: "Discard unsaved changes?" });
	});
});

/** Types over a field, then types the text that it showed. */
function changeAndUndo(name: string | RegExp) {
	const field = screen.getByRole<HTMLInputElement>("textbox", { name });
	const shown = field.value;
	fireEvent.change(field, { target: { value: `${shown} and more` } });
	expect(field.value).toBe(`${shown} and more`);
	fireEvent.change(field, { target: { value: shown } });
}

/** Chooses how the pull request details are read. Opens the sources first when they are closed. */
async function chooseCore(choice: "Required" | "Optional" | "Off") {
	const name = "How Pull request details is read";
	if (screen.queryByRole("radiogroup", { name }) === null) {
		fireEvent.click(screen.getByRole("button", { name: "Choose sources" }));
	}
	const core = await screen.findByRole("radiogroup", { name });
	fireEvent.click(within(core).getByRole("radio", { name: choice }));
}

async function saveChanges(onSubmit: Mock<Submit>) {
	fireEvent.click(screen.getByRole("button", { name: "Save changes" }));
	await waitFor(() => expect(onSubmit).toHaveBeenCalledOnce());
	return submitted(onSubmit);
}

describe("a change that is undone", () => {
	const saved = practiceValueOf({
		appliesWhen: {
			anyOf: [{ changedPath: ["docs/**", "src/**"] }],
			otherwise: "The change touches no source file.\n",
		},
		reads: {
			...practiceValueOf().definition.reads,
			sources: [{ source: "scm.pull-request.core", need: "COMPLETE" }],
		},
		reviewedBy: {
			by: "HEPHAESTUS",
			humanReason: null,
			limits: [{ code: "RUNTIME_NOT_OBSERVED", description: "Runtime not observed.\n" }],
		},
		criteria: "Each change states its purpose.\r\nStay silent for updates.\r\n",
	});

	it.each([
		["the name", /^Name/u],
		["the criteria", /What to look for/u],
		["a condition", "File paths 1"],
		["the otherwise text", /^Otherwise/u],
		["a review limit", /^Description for limit 1/u],
	])("gives back the saved definition after %s", async (_field, name) => {
		vi.useFakeTimers({ shouldAdvanceTime: true });
		const onSubmit = vi.fn<Submit>();
		await renderEditForm(onSubmit, saved);
		// UI SDK reports a field that kept another value a second later, and that report fails the run.
		await act(async () => vi.advanceTimersByTimeAsync(1000));
		vi.useRealTimers();
		changeAndUndo(name);
		await expect(saveChanges(onSubmit)).resolves.toStrictEqual(saved);
	});

	it("gives a removed review limit its code back when it is typed again", async () => {
		const onSubmit = vi.fn<Submit>();
		await renderEditForm(onSubmit, saved);
		fireEvent.click(screen.getByRole("button", { name: "Remove limit 1" }));
		fireEvent.click(screen.getByRole("button", { name: "Add limit" }));
		fireEvent.change(screen.getByRole("textbox", { name: /^Description for limit 1/u }), {
			target: { value: "Runtime not observed." },
		});
		await expect(saveChanges(onSubmit)).resolves.toStrictEqual(saved);
	});

	it("saves a changed review limit as a new one, without the old code", async () => {
		const onSubmit = vi.fn<Submit>();
		await renderEditForm(onSubmit, saved);
		fireEvent.change(screen.getByRole("textbox", { name: /^Description for limit 1/u }), {
			target: { value: "Load not observed." },
		});
		const { definition } = await saveChanges(onSubmit);
		expect(definition.reviewedBy.limits).toStrictEqual([{ description: "Load not observed." }]);
	});

	it("gives back the reason why people review the practice, with its code", async () => {
		const people = practiceValueOf({
			reviewedBy: {
				by: "PEOPLE",
				humanReason: { code: "MEETING_NOT_CAPTURED", description: "Decided in a meeting.\n" },
				limits: [],
			},
		});
		const onSubmit = vi.fn<Submit>();
		await renderEditForm(onSubmit, people);
		changeAndUndo(/^Why do people review it/u);
		await expect(saveChanges(onSubmit)).resolves.toStrictEqual(people);
	});

	it("gives back a source that must be captured whole", async () => {
		const onSubmit = vi.fn<Submit>();
		await renderEditForm(onSubmit, saved);
		await chooseCore("Optional");
		await chooseCore("Required");
		await expect(saveChanges(onSubmit)).resolves.toStrictEqual(saved);
	});

	it("gives back a source that must be captured whole after the reviewer changed too", async () => {
		const onSubmit = vi.fn<Submit>();
		await renderEditForm(onSubmit, saved);
		await chooseCore("Optional");
		fireEvent.click(screen.getByRole("radio", { name: /^Nobody/u }));
		fireEvent.click(screen.getByRole("radio", { name: /^Hephaestus/u }));
		await chooseCore("Required");
		await expect(saveChanges(onSubmit)).resolves.toStrictEqual(saved);
	});

	it("does not carry whole capture to another kind of work", async () => {
		await renderCreateForm(vi.fn());
		await chooseCore("Required");
		fireEvent.click(await screen.findByRole("checkbox", { name: "Must be captured whole" }));
		await waitFor(() =>
			expect(
				screen
					.getByRole("checkbox", { name: "Must be captured whole" })
					.getAttribute("aria-checked"),
			).toBe("true"),
		);
		await chooseCore("Off");
		fireEvent.click(screen.getByRole("radio", { name: /^Pull request review/u }));
		// The sources of the new kind start closed.
		await waitFor(() =>
			expect(
				screen.queryByRole("radiogroup", { name: "How Pull request details is read" }),
			).toBeNull(),
		);
		await chooseCore("Required");
		const whole = await screen.findByRole("checkbox", { name: "Must be captured whole" });
		expect(whole.getAttribute("aria-checked")).toBe("false");
	});

	it("gives back the values of a condition after its kind", async () => {
		const user = userEvent.setup();
		const onSubmit = vi.fn<Submit>();
		await renderEditForm(onSubmit, saved);
		const chooseKind = async (label: string) => {
			await user.click(screen.getByRole("combobox", { name: "Condition 1" }));
			await user.click(await screen.findByRole("option", { name: label }));
		};
		await chooseKind("The work has merged");
		await waitFor(() => expect(screen.queryByRole("textbox", { name: "File paths 1" })).toBeNull());
		await chooseKind("A file changed");
		await screen.findByRole("textbox", { name: "File paths 1" });
		await expect(saveChanges(onSubmit)).resolves.toStrictEqual(saved);
	});

	it("leaves the page without a question", async () => {
		const { router } = await renderEditForm(vi.fn(), saved);
		changeAndUndo(/^Description for limit 1/u);
		fireEvent.click(screen.getByRole("link", { name: "Cancel" }));
		await waitFor(() => expect(router.state.location.pathname).toBe("/"));
		expect(screen.queryByRole("alertdialog")).toBeNull();
	});
});

describe("the practice script section", () => {
	it("waits closed as the built-in review, and links its guide", async () => {
		await renderCreateForm(vi.fn());
		const section = screen.getByRole("button", { name: /^Script/u });
		expect(section.getAttribute("aria-expanded")).toBe("false");
		screen.getByText(/^Built-in\./u);
		fireEvent.click(section);

		const guide = await screen.findByRole("link", { name: /^Write a practice script/u });
		// A test build is not a release, so it reads the docs of the next release.
		expect(guide.getAttribute("href")).toBe(
			"https://docs.hephaestus.build/next/admin/practice-scripts",
		);
	});

	it("opens with the script a practice already has", async () => {
		await renderEditForm(vi.fn(), practiceValueOf({ script: "export default 1;" }));
		const section = screen.getByRole("button", { name: /^Script/u });
		expect(section.getAttribute("aria-expanded")).toBe("true");
	});

	it("refuses a script that is too long, with the error where the summary links", async () => {
		const onSubmit = vi.fn();
		await renderEditForm(onSubmit, practiceValueOf({ script: "x".repeat(100_001) }));
		const message = "Shorten the practice script to at most 100,000 characters.";
		expect(screen.queryByText(message)).toBeNull();
		fireEvent.click(screen.getByRole("button", { name: "Save changes" }));

		const link = screen.getByRole("link", { name: message });
		const error = screen
			.getAllByRole("alert")
			.find((alert) => `#${alert.id}` === link.getAttribute("href"));
		expect(error?.textContent).toBe(message);
		expect(onSubmit).not.toHaveBeenCalled();
	});

	it("is not offered while people review the practice", async () => {
		await renderEditForm(vi.fn());
		fireEvent.click(screen.getByRole("radio", { name: /^People/u }));
		expect(screen.queryByRole("button", { name: /^Script/u })).toBeNull();
	});
});

describe("the long text fields of the practice", () => {
	it("are found by the page tools as textareas, each with its label", async () => {
		await renderCreateForm(vi.fn());
		const { agent } = await pageBridge();

		await expect(agent.query({ kind: "textarea" })).resolves.toMatchObject([
			{ label: "What to look for *" },
			{ label: "Why it matters" },
			{ label: "What good looks like" },
			{ label: "Going well" },
			{ label: "SVG markup" },
			{ label: "Guide text" },
		]);
	});
});
