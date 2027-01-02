import { MonitorIcon, MoonIcon, SunIcon } from "lucide-react";

import { SegmentedControl, SegmentedControlItem } from "@/components/ui/segmented-control";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";
import { SETTINGS } from "@/domain/navigation/settings-pages";
import type { Theme } from "@/runtime/theme/theme-cookie";

import { SettingsRow } from "@/modules/platform/navigation/shared/SettingsGroup";

export interface ThemeSettingProps {
	theme: Theme;
	onThemeChange: (theme: Theme) => void;
}

const THEMES = [
	{ theme: "system", label: "System", icon: MonitorIcon },
	{ theme: "light", label: "Light", icon: SunIcon },
	{ theme: "dark", label: "Dark", icon: MoonIcon },
] as const satisfies readonly { theme: Theme; label: string; icon: unknown }[];

/** Light, dark, or whatever the device uses. This browser keeps the choice. */
export function ThemeSetting({ theme, onThemeChange }: ThemeSettingProps) {
	return (
		<SettingsRow id="theme" label={SETTINGS.theme.label}>
			<SegmentedControl
				aria-label={SETTINGS.theme.label}
				value={theme}
				onValueChange={(next) => {
					if (next !== null) {
						onThemeChange(next);
					}
				}}
			>
				{THEMES.map(({ theme: value, label, icon: Icon }) => (
					<Tooltip key={value}>
						<TooltipTrigger render={<SegmentedControlItem value={value} aria-label={label} />}>
							<Icon aria-hidden />
						</TooltipTrigger>
						<TooltipContent>{label}</TooltipContent>
					</Tooltip>
				))}
			</SegmentedControl>
		</SettingsRow>
	);
}
