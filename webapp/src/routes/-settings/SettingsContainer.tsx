import { Navigate, useLocation, useNavigate, useRouter } from "@tanstack/react-router";
import { useState } from "react";

import { useActiveWorkspaceSlug } from "@/app/access/use-active-workspace";
import { searchableSettings } from "@/app/settings/searchable-settings";
import { SettingsDialog } from "@/areas/accounts/account/settings/SettingsDialog";
import {
	FIRST_SETTINGS_SECTION,
	settingPlace,
	settingsIn,
	settingsAddress,
	settingsLink,
	settingsState,
	type SettingId,
	type SettingsSectionId,
	type SettingsView,
} from "@/domain/navigation/settings-pages";
import { useIsMobile } from "@/lib/hooks/use-mobile";
import { SettingsTargetContext } from "@/modules/platform/navigation/shared/SettingsGroup";

import { useAvailableSettings } from "@/areas/accounts/privacy/hooks/use-available-settings";
import { EmailPreferencesContainer } from "@/modules/notifications/subscriptions/EmailPreferencesContainer";
import { AccountSettings } from "./AccountSettings";
import { AiSettings } from "./AiSettings";
import { GeneralSettings } from "./GeneralSettings";
import { PrivacySettings } from "./PrivacySettings";
import { SecuritySettings } from "./SecuritySettings";

export interface SettingsContainerProps {
	/** What the address asks for. Absent while the settings are closed. */
	view: SettingsView | undefined;
	/** The address is the settings' own, such as from a shared link, so no page is open below them. */
	standalone?: boolean;
	/** Where focus goes on close: the menu that opened the settings is gone by then. */
	finalFocus?: () => HTMLElement | null;
}

/** The settings dialog and the address that it follows. */
export default function SettingsContainer({
	view: requested,
	standalone = false,
	finalFocus,
}: SettingsContainerProps) {
	const router = useRouter();
	const navigate = useNavigate();
	const narrow = useIsMobile();
	const location = useLocation();
	const { chromeWorkspaceSlug } = useActiveWorkspaceSlug();
	const { available, hasResearch, setupOwed } = useAvailableSettings();
	const settings = searchableSettings.filter(({ id }) => available.includes(id));
	// The last view stays while the dialog fades out.
	const [view, setView] = useState<SettingsView>(requested ?? "menu");
	if (requested !== undefined && requested !== view) {
		setView(requested);
	}
	const open = requested !== undefined;
	const depth = location.state.settingsDepth ?? 0;

	const asked = settingsIn(location.search);
	const shown = location.maskedLocation ?? location;
	const target = settingPlace(shown.hash)?.id;
	const returnTo = location.href;
	const section = view === "menu" ? FIRST_SETTINGS_SECTION : view;

	const linkTo = (next: SettingsSectionId, setting?: SettingId) => {
		// On a phone, a section comes after the list, so Back returns to it. In a wide window the
		// sections are side by side, so Back leaves the settings from any of them. Settings that opened
		// from a link have no page below them to close to, so they stay one entry.
		const stacked = narrow && (standalone || depth > 0);
		const nextDepth = stacked ? depth + 1 : depth;
		return standalone
			? {
					...settingsAddress(next, setting),
					replace: !stacked,
					state: settingsState(nextDepth, setting),
				}
			: { ...settingsLink(next, setting, nextDepth), replace: !stacked };
	};
	const back = () => {
		if (depth > (standalone ? 0 : 1)) {
			router.history.back();
		} else if (standalone) {
			void navigate({ ...settingsAddress("menu"), replace: true });
		} else {
			void navigate({ ...settingsLink("menu", undefined, depth), replace: true });
		}
	};
	const close = () => {
		if (standalone) {
			// A page tool can close this dialog, so it closes to a page whose load records nothing
			// (ADR 0170 decision 7). The workspace address opens the conversation, which records a read.
			void navigate(
				chromeWorkspaceSlug === undefined
					? { to: "/", replace: true }
					: {
							to: "/w/$workspaceSlug/work",
							params: { workspaceSlug: chromeWorkspaceSlug },
							search: { view: "yours" },
							replace: true,
						},
			);
		} else if (depth > 0) {
			router.history.go(-depth);
		} else {
			void navigate({
				to: ".",
				search: (previous) => ({ ...previous, settings: undefined }),
				hash: true,
				replace: true,
				resetScroll: false,
			});
		}
	};

	if (open && setupOwed) {
		// Setup can fall due again while a page is open, and the server then refuses every change here.
		return <SetupFirst returnTo={returnTo} />;
	}

	return (
		<>
			{/* Back from an outside sign-in, the browser shows the page's address with the parameter. The
			    location says so before the route's search does, so only the location decides. */}
			{!standalone && asked !== undefined && location.maskedLocation === undefined && (
				<Navigate {...settingsLink(asked, undefined, depth)} replace />
			)}
			<SettingsDialog
				open={open}
				view={view}
				available={settings}
				linkTo={linkTo}
				onBack={back}
				onClose={close}
				finalFocus={finalFocus}
			>
				<SettingsTargetContext
					value={
						target && {
							id: target,
							visit: [location.state.__TSR_key, location.state.settingsVisit].join(":"),
						}
					}
				>
					{section === "account" && <AccountSettings returnTo={returnTo} />}
					{section === "security" && <SecuritySettings returnTo={returnTo} />}
					{section === "general" && <GeneralSettings />}
					{section === "notifications" && <EmailPreferencesContainer />}
					{section === "ai" && <AiSettings returnTo={returnTo} />}
					{section === "privacy" && (
						<PrivacySettings
							returnTo={returnTo}
							slackTitle={settings.find(({ id }) => id === "slack")?.label}
							hasResearch={hasResearch}
						/>
					)}
				</SettingsTargetContext>
			</SettingsDialog>
		</>
	);
}

/** Keeps the address that it started from: on the way there, the location is already the setup's own. */
function SetupFirst({ returnTo }: { returnTo: string }) {
	const [origin] = useState(returnTo);
	return <Navigate to="/consent" search={{ returnTo: origin }} replace />;
}
