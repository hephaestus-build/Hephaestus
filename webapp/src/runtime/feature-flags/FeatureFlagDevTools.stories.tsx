import preview from "#.storybook/preview";

import { FeatureFlagDevToolsPanel } from "./FeatureFlagDevTools";
import { mockFeatureFlags } from "./testing";

/**
 * A floating dev-only panel that displays all feature flag states at a glance.
 * Appears in the bottom-right corner and toggles open on click to reveal a
 * sorted list of flags with on and off badges.
 *
 * In production this component renders nothing. The stories demonstrate the
 * presentational inner panel directly.
 */
const meta = preview.meta({
	component: FeatureFlagDevToolsPanel,
	parameters: {
		layout: "fullscreen",
		docs: {
			description: {
				component:
					"Dev-only floating panel showing all feature flag states. Click the Flags button to expand.",
			},
		},
	},
	tags: ["autodocs"],
	argTypes: {
		flags: {
			description: "Feature flags map — `undefined` renders “Not authenticated”",
			control: "object",
		},
		isLoading: {
			description: "Whether the flags are currently being fetched",
			control: "boolean",
		},
	},
});

/**
 * Default collapsed state — only the small "Flags" button is visible.
 * All flags disabled.
 */
export const Collapsed = meta.story({
	args: {
		flags: mockFeatureFlags(),
		isLoading: false,
	},
});

/**
 * All flags enabled — full green badges.
 */
export const AllEnabled = meta.story({
	args: {
		flags: mockFeatureFlags({
			PAGE_EXPERIENCE_METRICS: true,
			PAGE_TOOLS: true,
		}),
		isLoading: false,
	},
});

/**
 * Loading state — shows "Loading…" text when the panel is open.
 */
export const Loading = meta.story({
	args: {
		flags: undefined,
		isLoading: true,
	},
});

/**
 * Unauthenticated state — shows "Not authenticated" when flags are undefined
 * and loading is complete.
 */
export const NotAuthenticated = meta.story({
	args: {
		flags: undefined,
		isLoading: false,
	},
});
