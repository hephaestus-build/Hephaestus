import { ThemeSetting } from "@/areas/accounts/account/settings/ThemeSetting";
import { TimeZoneSetting } from "@/areas/accounts/account/settings/TimeZoneSetting";
import { browserTimeZone, TIME_ZONES } from "@/lib/dates";
import { panelState } from "@/lib/panel-state";
import { hasText } from "@/lib/text";
import { SettingsRows } from "@/modules/platform/navigation/shared/SettingsGroup";
import { useTheme } from "@/runtime/theme/ThemeContext";

import { useUserSettings } from "@/areas/accounts/account/hooks/use-user-settings";

export function GeneralSettings() {
	const { theme, setTheme } = useTheme();
	const { query, update, pending, write } = useUserSettings();
	const browserZone = browserTimeZone();
	return (
		<SettingsRows>
			<ThemeSetting theme={theme} onThemeChange={setTheme} />
			<TimeZoneSetting
				state={panelState(query, ({ timeZone }) => ({
					status: "ready" as const,
					timeZone: hasText(timeZone) ? timeZone : undefined,
					pending,
					saveFailed: write.isError && write.variables.body.timeZone !== undefined,
					onChange: (next: string) => update({ timeZone: next }),
				}))}
				suggestedTimeZone={TIME_ZONES.includes(browserZone) ? browserZone : "UTC"}
				zones={TIME_ZONES}
			/>
		</SettingsRows>
	);
}
