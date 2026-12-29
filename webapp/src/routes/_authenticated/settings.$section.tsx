import { createFileRoute, redirect } from "@tanstack/react-router";

import {
	isSettingsSection,
	SETTINGS,
	settingOf,
	settingsAddress,
} from "@/lib/commands/settings-pages";

export const Route = createFileRoute("/_authenticated/settings/$section")({
	beforeLoad: ({ params: { section } }) => {
		if (!isSettingsSection(section)) {
			// Such as `/settings/appearance`, or the name of one setting.
			const setting = settingOf(section);
			throw redirect({
				...(setting === undefined
					? settingsAddress("menu")
					: settingsAddress(SETTINGS[setting].section, setting)),
				replace: true,
			});
		}
	},
});
