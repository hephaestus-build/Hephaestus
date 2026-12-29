import { createFileRoute, redirect } from "@tanstack/react-router";

import { isSettingsSection, settingsAddress } from "@/lib/commands/settings-pages";

export const Route = createFileRoute("/_authenticated/settings/$section")({
	beforeLoad: ({ params: { section } }) => {
		if (!isSettingsSection(section)) {
			throw redirect({ ...settingsAddress("menu"), replace: true });
		}
	},
});
