import {
	createMemoryHistory,
	createRootRoute,
	createRouter,
	RouterProvider,
} from "@tanstack/react-router";
import { cleanup, render, screen, within } from "@testing-library/react";
import userEvent, { type UserEvent } from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";

import { buildFeedbackModeFixture, type GroupSpec } from "./fixtures";
import {
	PracticeFeedbackModeSection,
	type PracticeFeedbackModeSectionProps,
} from "./PracticeFeedbackModeSection";

afterEach(cleanup);

const groups: GroupSpec[] = [
	{
		slug: "hygiene",
		name: "Hygiene",
		practices: [{ name: "States the motivation" }, { name: "Links the issue", override: "OFF" }],
	},
];
const fixture = buildFeedbackModeFixture({ workspaceDefault: "OFF", groups });

const actions = () => ({
	onOverridesOnlyChange: vi.fn<PracticeFeedbackModeSectionProps["onOverridesOnlyChange"]>(),
	onSetWorkspaceDefault: vi.fn<PracticeFeedbackModeSectionProps["onSetWorkspaceDefault"]>(),
	onClearWorkspaceDefault: vi.fn<PracticeFeedbackModeSectionProps["onClearWorkspaceDefault"]>(),
	onSetWorkspaceWorkCopy: vi.fn<PracticeFeedbackModeSectionProps["onSetWorkspaceWorkCopy"]>(),
	onSetSending: vi.fn<PracticeFeedbackModeSectionProps["onSetSending"]>(),
	onSetGroupFeedbackMode: vi.fn<PracticeFeedbackModeSectionProps["onSetGroupFeedbackMode"]>(),
	onClearGroupFeedbackMode: vi.fn<PracticeFeedbackModeSectionProps["onClearGroupFeedbackMode"]>(),
	onSetGroupWorkCopy: vi.fn<PracticeFeedbackModeSectionProps["onSetGroupWorkCopy"]>(),
	onSetPracticeFeedbackMode: vi.fn<PracticeFeedbackModeSectionProps["onSetPracticeFeedbackMode"]>(),
	onClearPracticeFeedbackMode:
		vi.fn<PracticeFeedbackModeSectionProps["onClearPracticeFeedbackMode"]>(),
	onSetPracticeWorkCopy: vi.fn<PracticeFeedbackModeSectionProps["onSetPracticeWorkCopy"]>(),
	onBulkSetFeedbackMode: vi.fn<PracticeFeedbackModeSectionProps["onBulkSetFeedbackMode"]>(),
	onBulkSetReviewer: vi.fn<PracticeFeedbackModeSectionProps["onBulkSetReviewer"]>(),
});

async function show(tree?: PracticeFeedbackModeSectionProps["tree"]) {
	const calls = actions();
	// A practice's name is a link, so the tab needs a router around it.
	const route = createRootRoute({
		component: () => (
			<PracticeFeedbackModeSection
				workspaceSlug="acme"
				practiceSettings={fixture.practiceSettings}
				feedbackSettings={fixture.feedbackSettings}
				tree={
					tree ?? {
						status: "ready",
						rollup: fixture.rollup,
						groups: fixture.groups,
						practices: fixture.practices,
					}
				}
				pending={{
					workspaceDefault: false,
					sending: false,
					groupSlugs: new Set(),
					practiceSlugs: new Set(),
					bulk: null,
				}}
				overridesOnly={false}
				{...calls}
			/>
		),
	});
	const router = createRouter({ routeTree: route, history: createMemoryHistory() });
	render(<RouterProvider router={router} />);
	await screen.findByRole("radiogroup", { name: "Workspace feedback mode" });
	return calls;
}

const automatic = async (user: UserEvent, ladder: string) =>
	user.click(
		within(screen.getByRole("radiogroup", { name: ladder })).getByRole("radio", {
			name: "Automatic",
		}),
	);

async function answer(user: UserEvent, button: string) {
	const dialog = await screen.findByRole("alertdialog");
	await user.click(within(dialog).getByRole("button", { name: button }));
}

async function changeSelected(user: UserEvent, item: string) {
	await user.click(screen.getByRole("button", { name: "Change selected practices" }));
	await user.click(await screen.findByRole("menuitem", { name: item }));
}

describe("the feedback mode tab", () => {
	it("asks before the workspace, a group or a practice starts to send by itself", async () => {
		const user = userEvent.setup();
		const calls = await show();
		await user.click(screen.getByRole("button", { name: /^Hygiene/u }));

		await automatic(user, "Workspace feedback mode");
		expect(calls.onSetWorkspaceDefault).not.toHaveBeenCalled();
		await answer(user, "Send automatically");
		await automatic(user, "Feedback mode for Hygiene");
		await answer(user, "Send automatically");
		await automatic(user, "Feedback mode for States the motivation");
		await answer(user, "Cancel");

		expect(calls.onSetWorkspaceDefault).toHaveBeenCalledExactlyOnceWith("AUTOMATIC");
		expect(calls.onSetGroupFeedbackMode).toHaveBeenCalledExactlyOnceWith("hygiene", "AUTOMATIC");
		expect(calls.onSetPracticeFeedbackMode).not.toHaveBeenCalled();
	});

	it("asks once for all selected practices, and needs a reason to leave them to people", async () => {
		const user = userEvent.setup();
		const calls = await show();
		await user.click(screen.getByRole("button", { name: /^Hygiene/u }));
		await user.click(screen.getByRole("button", { name: "Select all 2 practices in Hygiene" }));
		const slugs = fixture.practices.map((practice) => practice.slug);

		await changeSelected(user, "Automatic");
		await answer(user, "Send automatically");
		expect(calls.onBulkSetFeedbackMode).toHaveBeenCalledExactlyOnceWith(slugs, "AUTOMATIC");

		await changeSelected(user, "People");
		const dialog = await screen.findByRole("alertdialog");
		const confirm = within(dialog).getByRole("button", { name: "Let people review them" });
		expect(confirm.hasAttribute("disabled")).toBe(true);
		await user.type(within(dialog).getByRole("textbox"), "Taught in class.");
		await user.click(confirm);

		expect(calls.onBulkSetReviewer).toHaveBeenCalledExactlyOnceWith(slugs, {
			by: "PEOPLE",
			reason: "Taught in class.",
		});
	});

	it("keeps the workspace settings usable when the practices did not load", async () => {
		const onRetry = vi.fn<() => void>();
		const calls = await show({
			status: "error",
			error: new Error("503"),
			pending: false,
			onRetry,
		});

		screen.getByText("We could not load the practices");
		await userEvent.click(screen.getByRole("button", { name: /retry|try again/iu }));
		await userEvent.click(screen.getByRole("switch", { name: "Send feedback" }));

		expect(onRetry).toHaveBeenCalledOnce();
		expect(calls.onSetSending).toHaveBeenCalledWith({ deliveryStatus: "PAUSED" });
	});

	it("says where to add practices when there are none", async () => {
		await show({ status: "ready", rollup: fixture.rollup, groups: [], practices: [] });

		screen.getByText("No practices yet");
	});
});
