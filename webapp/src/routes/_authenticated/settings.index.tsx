import { createFileRoute, redirect } from "@tanstack/react-router";

import { settingPlace, settingsAddress } from "@/domain/navigation/settings-pages";

export const Route = createFileRoute("/_authenticated/settings/")({
	// Comments, emails and sign-in name a setting by its fragment alone, such as `/settings#passkeys`.
	beforeLoad: ({ location }) => {
		const setting = settingPlace(location.hash);
		if (setting !== undefined) {
			throw redirect({ ...settingsAddress(setting.section, setting.id), replace: true });
		}
	},
});
