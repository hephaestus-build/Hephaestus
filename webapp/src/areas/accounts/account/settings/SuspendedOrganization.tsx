import { Button } from "@/components/ui/button";
import { SettingsGroup } from "@/modules/platform/navigation/shared/SettingsGroup";
import { DeleteAccountSetting, type DeleteAccountSettingProps } from "./DeleteAccountSetting";
import { ExportDataSetting, type ExportDataSettingProps } from "./ExportDataSetting";

interface SuspendedOrganizationProps {
	dataExport: ExportDataSettingProps;
	deletion: DeleteAccountSettingProps;
	onSignOut: () => void;
}

export function SuspendedOrganization({
	dataExport,
	deletion,
	onSignOut,
}: SuspendedOrganizationProps) {
	return (
		<div className="mx-auto grid max-w-2xl gap-6 px-4 py-10" data-agent-hidden>
			<header className="space-y-2">
				<h1 className="text-xl font-semibold">This organization is suspended</h1>
				<p className="text-sm text-muted-foreground">
					You can still export your data or delete your account.
				</p>
			</header>
			<SettingsGroup title="Your data" level={2}>
				<ExportDataSetting {...dataExport} />
				<DeleteAccountSetting {...deletion} />
			</SettingsGroup>
			<Button className="justify-self-start" variant="outline" onClick={onSignOut}>
				Sign out
			</Button>
		</div>
	);
}
