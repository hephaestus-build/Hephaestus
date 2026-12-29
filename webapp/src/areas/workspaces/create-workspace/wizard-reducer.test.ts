import { describe, expect, it } from "vitest";

import type { GitLabGroup, GitLabTokenValidationResponse } from "@/api/types.gen";
import {
	createInitialWizardState,
	hasProjectChoice,
	isForCurrentGroup,
	projectSelectionOf,
	type WizardState,
	wizardReducer,
} from "@/areas/workspaces/create-workspace/wizard-context";

const initialWizardState = createInitialWizardState("https://gitlab.lrz.de");
const validTokenValidation: GitLabTokenValidationResponse = { username: "admin", userId: 42 };
const request = {
	serverUrl: initialWizardState.serverUrl,
	accessToken: initialWizardState.accessToken,
};
const sampleGroup: GitLabGroup = {
	id: 1,
	name: "Hephaestus",
	fullPath: "ls1intum/hephaestus",
	visibility: "public",
};
function stateAt(step: 1 | 2 | 3, overrides: Partial<WizardState> = {}): WizardState {
	const base: Record<1 | 2 | 3, Partial<WizardState>> = {
		1: {},
		2: { step: 2, tokenValidationResult: validTokenValidation },
		3: {
			step: 3,
			tokenValidationResult: validTokenValidation,
			selectedGroup: sampleGroup,
		},
	};
	return { ...initialWizardState, ...base[step], ...overrides };
}

/** Step 3 with selected projects chosen: `ids`, in the order they were chosen. */
function choosing(...ids: number[]): WizardState {
	let state = wizardReducer(stateAt(3), { type: "SET_PROJECT_SCOPE", scope: "SELECTED" });
	for (const projectId of ids) {
		state = wizardReducer(state, { type: "SET_PROJECT_SELECTED", projectId, selected: true });
	}
	return state;
}

describe("wizardReducer", () => {
	describe("SET_PAT", () => {
		it("sets the PAT and clears tokenValidation result", () => {
			const state = stateAt(1, { tokenValidationResult: validTokenValidation });
			const result = wizardReducer(state, { type: "SET_PAT", value: "glpat-new" });
			expect(result.accessToken).toBe("glpat-new");
			expect(result.tokenValidationResult).toBeNull();
		});
	});

	describe("SET_TOKEN_VALIDATION_RESULT", () => {
		it("stores the tokenValidation result", () => {
			const result = wizardReducer(initialWizardState, {
				type: "SET_TOKEN_VALIDATION_RESULT",
				result: validTokenValidation,
				request,
			});
			expect(result.tokenValidationResult).toStrictEqual(validTokenValidation);
		});

		it("drops a result for a token edited since the request", () => {
			const state = stateAt(1, { accessToken: "glpat-edited" });
			const result = wizardReducer(state, {
				type: "SET_TOKEN_VALIDATION_RESULT",
				result: validTokenValidation,
				request: { ...request, accessToken: "glpat-sent" },
			});
			expect(result).toBe(state);
		});
	});

	describe("ADVANCE_TO_GROUPS", () => {
		it("advances from step 1 to step 2", () => {
			const result = wizardReducer(initialWizardState, {
				type: "ADVANCE_TO_GROUPS",
				request,
			});
			expect(result.step).toBe(2);
		});

		it("drops groups listed for a token edited since the request", () => {
			const state = stateAt(1, { accessToken: "glpat-edited" });
			const result = wizardReducer(state, { type: "ADVANCE_TO_GROUPS", request });
			expect(result).toBe(state);
		});

		it("rejects advancement from step 2 (guard)", () => {
			const state = stateAt(2);
			const result = wizardReducer(state, { type: "ADVANCE_TO_GROUPS", request });
			// unchanged reference
			expect(result).toBe(state);
		});

		it("rejects advancement from step 3 (guard)", () => {
			const state = stateAt(3);
			const result = wizardReducer(state, { type: "ADVANCE_TO_GROUPS", request });
			expect(result).toBe(state);
		});
	});

	describe("SELECT_GROUP", () => {
		it("selects a group on step 2", () => {
			const state = stateAt(2);
			const result = wizardReducer(state, { type: "SELECT_GROUP", group: sampleGroup });
			expect(result.selectedGroup).toStrictEqual(sampleGroup);
		});

		it("rejects selection from step 1 (guard)", () => {
			const state = stateAt(1);
			const result = wizardReducer(state, { type: "SELECT_GROUP", group: sampleGroup });
			expect(result).toBe(state);
		});

		it("rejects selection from step 3 (guard)", () => {
			const state = stateAt(3);
			const result = wizardReducer(state, { type: "SELECT_GROUP", group: sampleGroup });
			expect(result).toBe(state);
		});
	});

	describe("ADVANCE_TO_CONFIGURE", () => {
		it("advances from step 2 to step 3 when group is selected", () => {
			const state = stateAt(2, { selectedGroup: sampleGroup });
			const result = wizardReducer(state, { type: "ADVANCE_TO_CONFIGURE" });
			expect(result.step).toBe(3);
		});

		it("auto-populates displayName and slug from group name", () => {
			const state = stateAt(2, { selectedGroup: sampleGroup });
			const result = wizardReducer(state, { type: "ADVANCE_TO_CONFIGURE" });
			expect(result.displayName).toBe("Hephaestus");
			expect(result.workspaceSlug).toBe("hephaestus");
		});

		it("preserves existing displayName and slug (no overwrite)", () => {
			const state = stateAt(2, {
				selectedGroup: sampleGroup,
				displayName: "Custom Name",
				workspaceSlug: "custom-slug",
			});
			const result = wizardReducer(state, { type: "ADVANCE_TO_CONFIGURE" });
			expect(result.displayName).toBe("Custom Name");
			expect(result.workspaceSlug).toBe("custom-slug");
		});

		it("rejects advancement when no group is selected (guard)", () => {
			const state = stateAt(2, { selectedGroup: null });
			const result = wizardReducer(state, { type: "ADVANCE_TO_CONFIGURE" });
			expect(result).toBe(state);
		});

		it("rejects advancement from step 1 (guard)", () => {
			const state = stateAt(1, { selectedGroup: sampleGroup });
			const result = wizardReducer(state, { type: "ADVANCE_TO_CONFIGURE" });
			expect(result).toBe(state);
		});

		it("rejects advancement from step 3 (guard)", () => {
			const state = stateAt(3);
			const result = wizardReducer(state, { type: "ADVANCE_TO_CONFIGURE" });
			expect(result).toBe(state);
		});
	});

	describe("SET_DISPLAY_NAME", () => {
		it("sets the display name", () => {
			const result = wizardReducer(stateAt(3), { type: "SET_DISPLAY_NAME", value: "My WS" });
			expect(result.displayName).toBe("My WS");
		});
	});

	describe("SET_SLUG", () => {
		it("sets the slug and manual flag", () => {
			const result = wizardReducer(stateAt(3), {
				type: "SET_SLUG",
				value: "my-ws",
				manual: true,
			});
			expect(result.workspaceSlug).toBe("my-ws");
			expect(result.slugManuallyEdited).toBe(true);
		});

		it("sets auto-generated slug with manual false", () => {
			const result = wizardReducer(stateAt(3), {
				type: "SET_SLUG",
				value: "auto-slug",
				manual: false,
			});
			expect(result.workspaceSlug).toBe("auto-slug");
			expect(result.slugManuallyEdited).toBe(false);
		});

		it("keeps what was typed, so the field never moves the caret", () => {
			const result = wizardReducer(stateAt(3), {
				type: "SET_SLUG",
				value: "My Team",
				manual: true,
			});
			expect(result.workspaceSlug).toBe("My Team");
		});
	});

	describe("GO_BACK", () => {
		it("returns same state from step 1 (no-op)", () => {
			const state = stateAt(1);
			const result = wizardReducer(state, { type: "GO_BACK" });
			expect(result).toBe(state);
		});

		it("goes from step 2 to step 1, clearing downstream state", () => {
			const state = stateAt(2, { selectedGroup: sampleGroup });
			const result = wizardReducer(state, { type: "GO_BACK" });
			expect(result.step).toBe(1);
			expect(result.selectedGroup).toBeNull();
			expect(result.displayName).toBe("");
			expect(result.workspaceSlug).toBe("");
		});

		it("goes from step 3 to step 2, clearing step-3 state but keeping the group", () => {
			const state = stateAt(3, {
				displayName: "Test",
				workspaceSlug: "test",
				slugManuallyEdited: true,
			});
			const result = wizardReducer(state, { type: "GO_BACK" });
			expect(result.step).toBe(2);
			expect(result.displayName).toBe("");
			expect(result.workspaceSlug).toBe("");
			expect(result.slugManuallyEdited).toBe(false);
			// The group stays chosen.
			expect(result.selectedGroup).toStrictEqual(sampleGroup);
		});
	});

	describe("project choice", () => {
		it("starts at all projects, which sends no project IDs", () => {
			const state = stateAt(3);
			expect(state.projectScope).toBe("ALL");
			expect(hasProjectChoice(state)).toBe(true);
			expect(projectSelectionOf(state)).toStrictEqual({ repositorySelection: "ALL" });
		});

		it("sends the chosen IDs only while selected projects is the choice, and keeps them across a switch", () => {
			const chosen = choosing(11, 12);
			expect(projectSelectionOf(chosen)).toStrictEqual({
				repositorySelection: "SELECTED",
				selectedProjectIds: [11, 12],
			});

			const all = wizardReducer(chosen, { type: "SET_PROJECT_SCOPE", scope: "ALL" });
			expect(projectSelectionOf(all)).toStrictEqual({ repositorySelection: "ALL" });

			const again = wizardReducer(all, { type: "SET_PROJECT_SCOPE", scope: "SELECTED" });
			expect(projectSelectionOf(again)).toStrictEqual({
				repositorySelection: "SELECTED",
				selectedProjectIds: [11, 12],
			});
		});

		it("cannot send selected projects until one is chosen, and again once the last is unchosen", () => {
			const none = choosing();
			expect(hasProjectChoice(none)).toBe(false);

			const one = choosing(11);
			expect(hasProjectChoice(one)).toBe(true);
			const unchosen = wizardReducer(one, {
				type: "SET_PROJECT_SELECTED",
				projectId: 11,
				selected: false,
			});
			expect(unchosen.selectedProjectIds).toStrictEqual([]);
			expect(hasProjectChoice(unchosen)).toBe(false);
		});

		it("keeps one entry per project when it is chosen twice", () => {
			const twice = wizardReducer(choosing(11), {
				type: "SET_PROJECT_SELECTED",
				projectId: 11,
				selected: true,
			});
			expect(twice.selectedProjectIds).toStrictEqual([11]);
		});

		it("refuses a project ID the server would refuse", () => {
			const state = choosing(11);
			for (const projectId of [0, -3]) {
				expect(
					wizardReducer(state, { type: "SET_PROJECT_SELECTED", projectId, selected: true }),
				).toBe(state);
			}
		});

		it("chooses projects only on the configure step", () => {
			const state = stateAt(2);
			expect(wizardReducer(state, { type: "SET_PROJECT_SCOPE", scope: "SELECTED" })).toBe(state);
			expect(
				wizardReducer(state, { type: "SET_PROJECT_SELECTED", projectId: 11, selected: true }),
			).toBe(state);
		});

		it("forgets the projects when the user goes back to choose a group or a token", () => {
			const toGroups = wizardReducer(choosing(11), { type: "GO_BACK" });
			expect(toGroups.step).toBe(2);
			expect(toGroups.projectScope).toBe("ALL");
			expect(toGroups.selectedProjectIds).toStrictEqual([]);

			const toToken = wizardReducer(stateAt(2, { selectedProjectIds: [11] }), { type: "GO_BACK" });
			expect(toToken.selectedProjectIds).toStrictEqual([]);

			const newToken = wizardReducer(stateAt(1, { selectedProjectIds: [11] }), {
				type: "SET_PAT",
				value: "glpat-other",
			});
			expect(newToken.projectScope).toBe("ALL");
			expect(newToken.selectedProjectIds).toStrictEqual([]);
		});

		it("selects a project chosen before a new sign-in once, when the new token lists it", () => {
			const restored = wizardReducer(
				{ ...stateAt(2), selectedGroup: sampleGroup },
				{
					type: "ADVANCE_TO_CONFIGURE",
					draft: {
						displayName: "Team",
						workspaceSlug: "team",
						slugManuallyEdited: true,
						projectScope: "SELECTED",
						selectedProjectIds: [11, 13],
					},
				},
			);
			expect(hasProjectChoice(restored)).toBe(false);
			expect(restored.unlistedProjectIds).toStrictEqual([11, 13]);

			const listed = wizardReducer(restored, { type: "PROJECTS_LISTED", projectIds: [11, 12] });
			expect(listed.selectedProjectIds).toStrictEqual([11]);
			expect(listed.unlistedProjectIds).toStrictEqual([13]);

			// The reader removes it, and the same page comes back.
			const removed = wizardReducer(listed, {
				type: "SET_PROJECT_SELECTED",
				projectId: 11,
				selected: false,
			});
			expect(wizardReducer(removed, { type: "PROJECTS_LISTED", projectIds: [11, 12] })).toBe(
				removed,
			);
			expect(wizardReducer(listed, { type: "GO_BACK" }).unlistedProjectIds).toStrictEqual([]);
		});

		it("takes a project list only for the current token and group", () => {
			const state = stateAt(3, { accessToken: "glpat-now" });
			const current = {
				accessToken: "glpat-now",
				groupFullPath: sampleGroup.fullPath,
			};
			expect(isForCurrentGroup(state, current)).toBe(true);
			expect(isForCurrentGroup(state, { ...current, accessToken: "glpat-then" })).toBe(false);
			expect(isForCurrentGroup(state, { ...current, groupFullPath: "ls1intum/artemis" })).toBe(
				false,
			);
		});
	});

	describe("integration flows", () => {
		it("full forward flow: step 1 → 2 → 3", () => {
			let state = initialWizardState;
			state = wizardReducer(state, { type: "SET_PAT", value: "glpat-test" });
			const sent = { serverUrl: state.serverUrl, accessToken: "glpat-test" };
			state = wizardReducer(state, {
				type: "SET_TOKEN_VALIDATION_RESULT",
				result: validTokenValidation,
				request: sent,
			});
			state = wizardReducer(state, {
				type: "ADVANCE_TO_GROUPS",
				request: sent,
			});
			expect(state.step).toBe(2);

			state = wizardReducer(state, { type: "SELECT_GROUP", group: sampleGroup });
			state = wizardReducer(state, { type: "ADVANCE_TO_CONFIGURE" });
			expect(state.step).toBe(3);
			expect(state.displayName).toBe("Hephaestus");
			expect(state.workspaceSlug).toBe("hephaestus");
		});

		it("round-trip: 1 → 2 → 3 → back → back → 1", () => {
			let state = initialWizardState;
			state = wizardReducer(state, { type: "ADVANCE_TO_GROUPS", request });
			state = wizardReducer(state, { type: "SELECT_GROUP", group: sampleGroup });
			state = wizardReducer(state, { type: "ADVANCE_TO_CONFIGURE" });
			expect(state.step).toBe(3);

			state = wizardReducer(state, { type: "GO_BACK" });
			expect(state.step).toBe(2);
			expect(state.displayName).toBe("");

			state = wizardReducer(state, { type: "GO_BACK" });
			expect(state.step).toBe(1);
			expect(state.selectedGroup).toBeNull();
		});

		it("back-and-forward picks up new group name", () => {
			const groupB: GitLabGroup = {
				id: 99,
				name: "New Group",
				fullPath: "org/new-group",
			};
			let state = initialWizardState;
			state = wizardReducer(state, { type: "ADVANCE_TO_GROUPS", request });
			state = wizardReducer(state, { type: "SELECT_GROUP", group: sampleGroup });
			state = wizardReducer(state, { type: "ADVANCE_TO_CONFIGURE" });
			expect(state.displayName).toBe("Hephaestus");

			// Go back, pick a different group, advance again
			state = wizardReducer(state, { type: "GO_BACK" });
			state = wizardReducer(state, { type: "SELECT_GROUP", group: groupB });
			state = wizardReducer(state, { type: "ADVANCE_TO_CONFIGURE" });
			// displayName was cleared on GO_BACK, so auto-populate uses new group
			expect(state.displayName).toBe("New Group");
			expect(state.workspaceSlug).toBe("new-group");
		});
	});
});
